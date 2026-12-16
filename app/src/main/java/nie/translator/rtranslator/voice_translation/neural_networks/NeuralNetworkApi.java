// Modified for MagiTranslator by the MagiTranslator contributors (2026); the changes are in the git history.
/*
 * Copyright 2016 Luca Martino.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copyFile of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package nie.translator.rtranslator.voice_translation.neural_networks;

import androidx.annotation.NonNull;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.FilenameUtils;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;

import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.tools.ErrorCodes;

public class NeuralNetworkApi {
    protected Global global;
    private ArrayList<Thread> pendingThreads= new ArrayList<>();
    public static boolean isVerifying = false;

    protected void addPendingThread(Thread thread){
        pendingThreads.add(thread);
    }

    protected Thread takePendingThread(){
        if(pendingThreads.size()>0) {
            return pendingThreads.remove(0);
        }else{
            return null;
        }
    }

    public static void testModelIntegrity(@NonNull String testModelPath, InitListener initListener){
        //we try to load the model in testModelPath, if we don't have an exception the model file is perfect, else we have an integrity problem
        try {
            isVerifying = true;
            File modelFile = new File(testModelPath);
            if(modelFile.exists()) {
                if (FilenameUtils.getExtension(testModelPath).equals("onnx")) {
                    OrtEnvironment onnxEnv = nie.translator.rtranslator.voice_translation.neural_networks.OrtRuntimeConfig.getEnvironment();
                    if (testModelPath.contains("detokenizer.onnx")) {
                        //read by Java (WhisperDetokenizer), not by onnxruntime: its BpeDecoder operator needed onnxruntime-extensions
                        nie.translator.rtranslator.voice_translation.neural_networks.voice.WhisperDetokenizer.load(modelFile);
                        isVerifying = false;
                        initListener.onInitializationFinished();
                        return;
                    }
                    try (OrtSession.SessionOptions testOptions = new OrtSession.SessionOptions()) {
                        nie.translator.rtranslator.voice_translation.neural_networks.OrtRuntimeConfig.configureSessionOptions(testOptions);   //the app-wide shared CPU pool (OrtRuntimeConfig)
                        testOptions.setMemoryPatternOptimization(false);
                        testOptions.setCPUArenaAllocator(false);
                        if (!testModelPath.contains("detokenizer.onnx")) {   //for Whisper_detokenizer.onnx we test with OnnxRuntime optimization because we do it that way in the Recognizer
                            testOptions.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.NO_OPT);
                        }
                        try (OrtSession testSession = onnxEnv.createSession(testModelPath, testOptions)) {
                        }
                    }
                }
                isVerifying = false;
                initListener.onInitializationFinished();
            }else{
                isVerifying = false;
                initListener.onError(new int[]{ErrorCodes.ERROR_LOADING_MODEL},0);
            }
        } catch (Exception e) {
            e.printStackTrace();
            isVerifying = false;
            initListener.onError(new int[]{ErrorCodes.ERROR_LOADING_MODEL},0);
        }
    }

    public static void testFolderIntegrity(@NonNull String testFolderPath, InitListener initListener){
        //we try to load the model in testModelPath, if we don't have an exception the model file is perfect, else we have an integrity problem
        try {
            isVerifying = true;
            File dir = new File(testFolderPath);
            Collection<File> files = FileUtils.listFiles(dir, null, true);
            try(OrtSession.SessionOptions testOptions = new OrtSession.SessionOptions()) {
                nie.translator.rtranslator.voice_translation.neural_networks.OrtRuntimeConfig.configureSessionOptions(testOptions);   //the app-wide shared CPU pool (OrtRuntimeConfig)
                testOptions.setMemoryPatternOptimization(false);
                testOptions.setCPUArenaAllocator(false);
                OrtEnvironment onnxEnv = nie.translator.rtranslator.voice_translation.neural_networks.OrtRuntimeConfig.getEnvironment();
                int loaded = 0;   //an empty folder (or one without any .onnx) is not a valid model
                for (File modelFile : files) {
                    if (Thread.currentThread().isInterrupted()) break;
                    if (modelFile.exists() && modelFile.getPath().contains("detokenizer.onnx")) {
                        nie.translator.rtranslator.voice_translation.neural_networks.voice.WhisperDetokenizer.load(modelFile);   //read by Java
                        loaded++;
                    } else if (modelFile.exists() && FilenameUtils.getExtension(modelFile.getPath()).equals("onnx")) {
                        if (!modelFile.getPath().contains("detokenizer.onnx")) {   //for Whisper_detokenizer.onnx we test with OnnxRuntime optimization because we do it that way in the Recognizer
                            testOptions.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.NO_OPT);
                        }else{
                            testOptions.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT);
                        }
                        try (OrtSession testSession = onnxEnv.createSession(modelFile.getPath(), testOptions)) {}
                        loaded++;
                    }
                }
                if (loaded == 0 && !Thread.currentThread().isInterrupted()) {
                    throw new java.io.FileNotFoundException("no model file in " + testFolderPath);
                }
            }
            isVerifying = false;
            if(!Thread.currentThread().isInterrupted()) {
                initListener.onInitializationFinished();
            }
        } catch (Exception e) {
            e.printStackTrace();
            isVerifying = false;
            initListener.onError(new int[]{ErrorCodes.ERROR_LOADING_MODEL},0);
        }
    }

    public interface InitListener{
        void onInitializationFinished();
        void onError(int[] reasons, long value);
    }
}
