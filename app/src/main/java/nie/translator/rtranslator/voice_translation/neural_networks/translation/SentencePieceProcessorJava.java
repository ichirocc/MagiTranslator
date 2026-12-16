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

package nie.translator.rtranslator.voice_translation.neural_networks.translation;

public class SentencePieceProcessorJava implements AutoCloseable {
    //specialTokens is an array containing the symbols that sentencepiece does not translate correctly (their index is equal to their ID)
    private final String[] specialTokens = {"<s>", "<pad>", "</s>", "<unk>"};

    //Used to load SentencePieceProcessorInterface.cpp with sentencepiece library on application startup
    static {
        nie.translator.rtranslator.tools.NativeLibs.load("sentencepiece-interface");
    }

    private long spProcessorPointer;   //0 once closed

    public SentencePieceProcessorJava(){
        spProcessorPointer=SentencePieceProcessorNative();
    }

    /**
     * Frees the native processor (and the vocabulary it holds). Idempotent. Call it when the tokenizer is replaced:
     * nothing freed it before, so every model load or switch left the previous one on the native heap.
     */
    // every method that reaches the native pointer holds this lock, so close() cannot free it while encode() /
    // IDToPiece() / decode() run on another thread (the tokenizer is closed when the model is switched)
    @Override
    public synchronized void close() {
        if (spProcessorPointer != 0) {
            destroyNative(spProcessorPointer);
            spProcessorPointer = 0;
        }
    }

    private long pointer() {
        long p = spProcessorPointer;
        if (p == 0) throw new IllegalStateException("SentencePiece processor closed");
        return p;
    }

    public synchronized void Load(String vocab_file){
        LoadNative(pointer(),vocab_file);
    }
    public synchronized int[] encode(String text){
        return encodeNative(pointer(),text);
    }
    public synchronized int PieceToID(String token){
        for (int i=0; i < specialTokens.length; i++){
            if(token.equals(specialTokens[i])){
                return i;
            }
        }
        return PieceToIDNative(pointer(),token)+1;
    }

    public synchronized String IDToPiece(int id){
        return IDToPieceNative(pointer(),id);
    }

    //this method not work (we convert one token at a time using IdToPiece to do the decode)
    /*public String decode(int[] ids){
        String text = decodeNative(spProcessorPointer,ids);
        if(text.charAt(0) == '_'){
            text = text.substring(1);
        }
        return text.replace('_', ' ');
    }*/

    private native long SentencePieceProcessorNative();
    private native void LoadNative(long processor, String vocab_file);
    private native int[] encodeNative(long processor, String text);
    private native int PieceToIDNative(long processor, String token);
    private native String IDToPieceNative(long processor, int id);   //through the synchronized IDToPiece only
    private native String decodeNative(long processor, int[] ids);
    private native void destroyNative(long processor);
}
