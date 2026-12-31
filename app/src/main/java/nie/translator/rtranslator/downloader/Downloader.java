// Modified for MagiTranslator by the MagiTranslator contributors (2026); the changes are in the git history.
package nie.translator.rtranslator.downloader;


import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;

import com.downloader.Error;
import com.downloader.OnCancelListener;
import com.downloader.OnDownloadListener;
import com.downloader.OnPauseListener;
import com.downloader.OnProgressListener;
import com.downloader.OnStartOrResumeListener;
import com.downloader.PRDownloader;
import com.downloader.Progress;
import com.downloader.Status;

import org.apache.commons.io.FileUtils;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import nie.translator.rtranslator.tools.DownloaderTools;
import nie.translator.rtranslator.voice_translation.neural_networks.NeuralNetworkApi;

public class Downloader {
    public static final int GENERAL_ERROR = 1;
    public static final int UNZIP_FAILED = 2;
    public static final int INTEGRITY_CHECK_FAILED = 3;
    public static final int SIGNATURE_INVALID = 5;   //MagiTranslator: the compiled-in model manifest fails its Ed25519 signature
    public static final int HASH_MISMATCH = 4;   //MagiTranslator: the downloaded file is not the pinned one (ModelSources)
    private Context context;
    private final DownloadGroupInfo downloadGroupInfo;
    private ClientCallback callback;
    private int lastDownloadSuccessIndex = -1;
    private int id;
    private Handler mainHandler;
    private boolean downloadsStarted = false;
    @Nullable
    private Thread unzipThread = null;
    @Nullable
    private Thread testIntegrityThread = null;
    /** the file being fetched over several connections (main thread); null when none, or when PRDownloader fetches it */
    @Nullable
    private ParallelDownload parallel = null;

    public Downloader(DownloadGroupInfo downloadGroupInfo, Context context, int id, ClientCallback callback) {
        this.downloadGroupInfo = downloadGroupInfo;
        this.mainHandler = new android.os.Handler(Looper.getMainLooper());
        //this.downloadGroupInfo.setRunningDownloadIndex(-1);
        this.context = context;
        this.id = id;
        this.callback = callback;
    }

    public void startDownloads(){
        if(!downloadsStarted && downloadGroupInfo.downloadsInfo.length > 0 && !downloadGroupInfo.isAllDownloadCompleted()) {
            downloadsStarted = true;
            // eventual resume of the download based on the previous ones that have been completed
            // (or start from 0 if none of the previous ones are completed)
            int startIndex = downloadGroupInfo.getRunningDownloadIndex() != -1 ? downloadGroupInfo.getRunningDownloadIndex() : findFirstIncompletedDownload();
            if(startIndex < 0) startIndex = 0;   //defensive: never index the array before the bounds check
            if(startIndex > 0) lastDownloadSuccessIndex = startIndex-1;
            if(startIndex < downloadGroupInfo.downloadsInfo.length) {
                DownloadInfo startDownload = downloadGroupInfo.downloadsInfo[startIndex];
                downloadGroupInfo.setRunningDownloadIndex(startIndex);
                int percentageTotalProgress = calculateTotalProgress(lastDownloadSuccessIndex + 1, 0);
                if (!startDownload.isDownloadCompleted()) {
                    startDownload(startIndex);
                } else {
                    if (startDownload.shouldUnzip() && !startDownload.isUnzipped()) {
                        unzipRunningDownloadAndTestIntegrity(percentageTotalProgress);
                    } else {
                        if (startDownload.shouldTestIntegrity() && !startDownload.isIntegrityTested()) {
                            testRunningDownloadIntegrity(percentageTotalProgress, startDownload.getInternalFolder());
                        } else {
                            startNextDownload();
                        }
                    }
                }
            }else{
                // the download group is completed even if for some errors the group is not marked as completed
                downloadGroupInfo.setAllDownloadCompleted(true);
                callback.onAllCompleted(downloadGroupInfo);
            }
        }
    }

    public void pauseDownloads(){
        stopGeneration++;   // integrity results of the run being paused are stale from now on
        int currentDownloadIndex = downloadGroupInfo.getRunningDownloadIndex();
        if(currentDownloadIndex != -1) {
            int downloadId = downloadGroupInfo.downloadsInfo[currentDownloadIndex].getDownloadId();
            Status status = PRDownloader.getStatus(downloadId);
            if(downloadGroupInfo.getRunningDownload().isDownloading()) {    //status == Status.QUEUED || status == Status.RUNNING || status == Status.UNKNOWN
                if (parallel != null) stopParallel(false);
                else PRDownloader.pause(downloadId);
            }else if(downloadGroupInfo.getRunningDownload().isUnzipping()){
                if(unzipThread != null){
                    unzipThread.interrupt();
                    //magi.214: forgotten at once (its own clearing is posted later): a resume right after the pause
                    //found it set and did not unzip at all; the old thread's posts see it is no longer this one
                    unzipThread = null;
                }
            }else if(downloadGroupInfo.getRunningDownload().isTestingIntegrity()){
                if(testIntegrityThread != null){
                    testIntegrityThread.interrupt();
                }
            }
            downloadGroupInfo.setRunningDownloadIndex(-1);
            downloadsStarted = false;
        }
    }

    // cancelDownloads() and the final move of a verified model are exclusive (ModelStore.Gate); the generation
    // tells a verification thread whether a cancel happened after it started
    private final Object installLock = new Object();
    private int installGeneration = 0;   // guarded by installLock
    // bumped (main thread) by pause and cancel: a result of the integrity test started before is ignored
    private int stopGeneration = 0;

    private ModelStore.Gate installGate(final int generation) {
        return new ModelStore.Gate() {
            @Override public Object lock() { return installLock; }
            @Override public boolean proceed() { return installGeneration == generation; }   // called holding installLock
        };
    }

    public void cancelDownloads(){
        synchronized (installLock) {   // exclusive with the move at the end of verifyHashThenContinue's install
            installGeneration++;
            cancelDownloadsLocked();
        }
    }

    private void cancelDownloadsLocked(){
        stopGeneration++;
        downloadsStarted = false;
        int currentDownloadIndex = downloadGroupInfo.getRunningDownloadIndex();
        if(currentDownloadIndex != -1) {
            if(downloadGroupInfo.getRunningDownload().isDownloading()) {
                // we cancel the current download
                if (parallel != null) stopParallel(true);
                else PRDownloader.cancel(downloadGroupInfo.downloadsInfo[currentDownloadIndex].getDownloadId());
            }else if(downloadGroupInfo.getRunningDownload().isUnzipping()){
                if(unzipThread != null){
                    unzipThread.interrupt();
                    //magi.214: forgotten at once (its own clearing is posted later): a resume right after the pause
                    //found it set and did not unzip at all; the old thread's posts see it is no longer this one
                    unzipThread = null;
                }
            }else if(downloadGroupInfo.getRunningDownload().isTestingIntegrity()){
                if(testIntegrityThread != null){
                    testIntegrityThread.interrupt();
                }
            }
        }
        downloadGroupInfo.setRunningDownloadIndex(-1);
        // we delete the already downloaded files of this group of download
        DownloaderTools.deleteDownloadedFiles(downloadGroupInfo);
    }

    public DownloadGroupInfo getDownloadGroupInfo() {
        return downloadGroupInfo;
    }

    public int getId() {
        return id;
    }

    @Override
    public boolean equals(@Nullable Object obj) {
        //magi.215: by the files held, for all three types (a Downloader against a Downloader or a ResourceManager fell
        //back to identity, while a DownloadGroupInfo against a Downloader compared files: not symmetric)
        if (obj == this) return true;
        if (obj instanceof DownloadGroupInfo || obj instanceof Downloader || obj instanceof nie.translator.rtranslator.settings.ResourceManager) {
            return downloadGroupInfo.equals(obj);
        }
        return false;
    }

    @Override
    public int hashCode() { return downloadGroupInfo.hashCode(); }   //magi.215: as DownloadGroupInfo

    public int findFirstIncompletedDownload(){
        return DownloaderTools.findFirstIncompletedDownload(downloadGroupInfo);
    }

    private void startDownload(int index){
        downloadGroupInfo.setRunningDownloadIndex(index);
        downloadGroupInfo.getRunningDownload().setCurrentError(-1);
        if (parallel != null) return;   //already being fetched
        int downloadId = downloadGroupInfo.downloadsInfo[index].getDownloadId();
        Status status = PRDownloader.getStatus(downloadId);
        if(downloadId != -1){
            if(status == Status.PAUSED){
                PRDownloader.resume(downloadId);  //resume if the download was paused during this lifetime of the app
                return;
            }else if (status == Status.RUNNING || status == Status.QUEUED) {
                // A download is already in progress.
                // Return early so we DO NOT start a duplicate download task.
                return;
            }
        }
        //start the download from scratch or resume it after the app has been restarted
        //MagiTranslator: the URL always comes from ModelSources, also for a download restored from the preferences
        //of an older version (which still holds the upstream URL)
        //MagiTranslator: a signed manifest with a wrong signature blocks every download (unsigned = hash-only, as before)
        if (!ManifestSignature.allowsDownload(ManifestSignature.check())) {
            DownloadInfo refused = downloadGroupInfo.downloadsInfo[index];
            Log.e("download error", "model manifest signature invalid, download refused");
            refused.setCurrentError(SIGNATURE_INVALID);
            downloadGroupInfo.setRunningDownloadIndex(-1);
            downloadsStarted = false;
            callback.onError(downloadGroupInfo, refused, SIGNATURE_INVALID);
            return;
        }
        //MagiTranslator: download into <dest>/.staging; the file is moved into place only after verification (ModelStore)
        java.io.File stagingDir = ModelStore.stagingDir(downloadGroupInfo.downloadsInfo[index].getDestinationPath());
        //noinspection ResultOfMethodCallIgnored
        stagingDir.mkdirs();
        startParallel(index, stagingDir);
    }

    /** Fetches the file over several connections (ParallelDownload); a server without ranges is left to PRDownloader. */
    private void startParallel(final int index, final File stagingDir) {
        final DownloadInfo info = downloadGroupInfo.downloadsInfo[index];
        final String address = ModelSources.downloadUrl(info.getName());   //PLaMo comes from its publisher, not the mirror
        final ParallelDownload[] self = new ParallelDownload[1];
        self[0] = new ParallelDownload(address, new File(stagingDir, info.getName()), (bytes, total) -> mainHandler.post(() -> {
            if (parallel == self[0]) showProgress(bytes);
        }));
        parallel = self[0];
        new Thread(() -> {
            //with the screen off the processor sleeps between packets and the download crawls
            android.os.PowerManager.WakeLock awake = context.getSystemService(android.os.PowerManager.class)
                    .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "MagiTranslator:download");
            awake.setReferenceCounted(false);
            awake.acquire(2 * 60 * 60 * 1000L);
            final long began = android.os.SystemClock.elapsedRealtime();
            final ParallelDownload.Result r;
            try {
                r = self[0].run();
            } finally {
                awake.release();
            }
            final long ms = android.os.SystemClock.elapsedRealtime() - began;
            Log.i("download", info.getName() + ": " + r + " after " + ms + " ms");
            mainHandler.post(() -> {
                if (parallel != self[0]) return;   //paused or cancelled meanwhile
                parallel = null;
                if (r == ParallelDownload.Result.DONE) {
                    //the SHA-256 is checked before the file counts as downloaded
                    if (downloadGroupInfo.getRunningDownloadIndex() == index && !info.isDownloadCompleted()) verifyHashThenContinue(index);
                } else if (r == ParallelDownload.Result.NO_RANGES) {
                    if (downloadGroupInfo.getRunningDownloadIndex() == index) startOneConnection(index, stagingDir);
                } else {
                    onDownloadError(String.valueOf(self[0].failure()));
                }
            });
        }, "download " + info.getName()).start();
    }

    private void stopParallel(boolean discard) {
        if (parallel == null) return;
        parallel.stop(discard);
        parallel = null;
    }

    /** The service ends: the pieces fetched so far stay for the next start. */
    void shutDown() { stopParallel(false); }

    private void showProgress(long bytes) {
        //here we return a value between 0 and 100 that represents the total progress made so far with the download
        int runningDownloadIndex = downloadGroupInfo.getRunningDownloadIndex();
        if (runningDownloadIndex == -1 || downloadGroupInfo.getRunningDownload().isDownloadCompleted()) return;
        int percentageTotalProgress = calculateTotalProgress(lastDownloadSuccessIndex, bytes / 1000);
        int percentageProgress = calculateProgress(runningDownloadIndex, bytes / 1000);
        downloadGroupInfo.setCurrentProgress(percentageTotalProgress);
        downloadGroupInfo.downloadsInfo[runningDownloadIndex].setCurrentProgress(percentageProgress);
        callback.onProgress(downloadGroupInfo, downloadGroupInfo.downloadsInfo[runningDownloadIndex], percentageTotalProgress, percentageProgress, false, false);
    }

    private void startOneConnection(int index, File stagingDir) {
        int downloadId = PRDownloader.download(ModelSources.downloadUrl(downloadGroupInfo.downloadsInfo[index].getName()),   //PLaMo comes from its publisher, not the mirror
                 stagingDir.getAbsolutePath(), downloadGroupInfo.downloadsInfo[index].getName())
                .build()
                .setOnStartOrResumeListener(new OnStartOrResumeListener() {
                    @Override
                    public void onStartOrResume() {

                    }
                })
                .setOnPauseListener(new OnPauseListener() {
                    @Override
                    public void onPause() {

                    }
                })
                .setOnCancelListener(new OnCancelListener() {
                    @Override
                    public void onCancel() {

                    }
                })
                .setOnProgressListener(new OnProgressListener() {
                    @Override
                    public void onProgress(Progress progress) {
                        showProgress(progress.currentBytes);
                    }
                })
                .start(new OnDownloadListener() {
                    @Override
                    public void onDownloadComplete() {
                        int runningDownloadIndex = downloadGroupInfo.getRunningDownloadIndex();
                        if(runningDownloadIndex != -1 && !downloadGroupInfo.getRunningDownload().isDownloadCompleted()) {
                            //MagiTranslator: check the SHA-256 before the file is marked as completed (hashing 1.5 GB
                            //takes seconds, so it runs off the main thread)
                            verifyHashThenContinue(runningDownloadIndex);
                        }
                    }

                    @Override
                    public void onError(Error error) {
                        onDownloadError(error.toString());
                    }
                });
        downloadGroupInfo.downloadsInfo[index].setDownloadId(downloadId);
    }

    private void verifyHashThenContinue(int runningDownloadIndex) {
        DownloadInfo download = downloadGroupInfo.downloadsInfo[runningDownloadIndex];
        final int generation;
        synchronized (installLock) { generation = installGeneration; }
        new Thread(() -> {
            //verify the staged file and move it into place atomically; a wrong file never reaches the active name.
            //A cancel during the hash check wins: the gate refuses the move (checked under installLock).
            ModelStore.Result r = ModelStore.install(download.getDestinationPath(), download.getName(), 0, installGate(generation));
            if (r == ModelStore.Result.CANCELLED) return;
            final boolean verified = r == ModelStore.Result.INSTALLED || r == ModelStore.Result.INSTALLED_WITH_PREVIOUS;
            mainHandler.post(() -> {
                if (downloadGroupInfo.getRunningDownloadIndex() != runningDownloadIndex) {
                    //paused during the hash check (a cancel never gets here: the gate refused the move). The model is
                    //installed, so record it: resuming goes on with unzip / integrity test instead of downloading it again
                    if (verified) {
                        download.setCurrentProgress(100);
                        download.setDownloadCompleted(true);
                    }
                    return;
                }
                if (verified) {
                    onVerifiedDownloadComplete();
                } else {
                    Log.e("download error", download.getName() + ": install refused (" + r + "), staged file deleted");
                    download.setCurrentError(HASH_MISMATCH);
                    downloadGroupInfo.setRunningDownloadIndex(-1);
                    downloadsStarted = false;
                    callback.onError(downloadGroupInfo, download, HASH_MISMATCH);
                }
            });
        }, "model-hash-check").start();
    }

    private void onVerifiedDownloadComplete() {
                        int runningDownloadIndex = downloadGroupInfo.getRunningDownloadIndex();
                        if(runningDownloadIndex != -1 && !downloadGroupInfo.getRunningDownload().isDownloadCompleted()) {
                            DownloadInfo finishedDownload = downloadGroupInfo.downloadsInfo[runningDownloadIndex];
                            int percentageTotalProgress = calculateTotalProgress(lastDownloadSuccessIndex + 1, 0);
                            downloadGroupInfo.setCurrentProgress(percentageTotalProgress);
                            downloadGroupInfo.downloadsInfo[runningDownloadIndex].setCurrentProgress(100);
                            downloadGroupInfo.downloadsInfo[runningDownloadIndex].setDownloadCompleted(true);
                            callback.onDownloadCompleted(downloadGroupInfo, downloadGroupInfo.downloadsInfo[runningDownloadIndex]);
                            if (finishedDownload.shouldUnzip()) {
                                unzipRunningDownloadAndTestIntegrity(percentageTotalProgress);
                            } else {
                                if (finishedDownload.shouldTestIntegrity()) {
                                    testRunningDownloadIntegrity(percentageTotalProgress, null);
                                } else {
                                    startNextDownload();
                                }
                            }
                        }
    }

    private void onDownloadError(String error) {
                        Log.e("download error", (downloadGroupInfo.getRunningDownload() != null ? downloadGroupInfo.getRunningDownload().getName() : "") + "    " + error);
                        int runningDownloadIndex = downloadGroupInfo.getRunningDownloadIndex();
                        if(runningDownloadIndex != -1 && !downloadGroupInfo.getRunningDownload().isDownloadCompleted()) {
                            DownloadInfo download = downloadGroupInfo.downloadsInfo[runningDownloadIndex];
                            downloadGroupInfo.downloadsInfo[runningDownloadIndex].setCurrentError(GENERAL_ERROR);
                            downloadGroupInfo.setRunningDownloadIndex(-1);
                            downloadsStarted = false;
                            callback.onError(downloadGroupInfo, download, GENERAL_ERROR);
                        }
    }

    private void unzipRunningDownloadAndTestIntegrity(int percentageTotalProgress){
        int runningDownloadIndex = downloadGroupInfo.getRunningDownloadIndex();
        if(runningDownloadIndex != -1) {
            downloadGroupInfo.getRunningDownload().setCurrentError(-1);
            DownloadInfo finishedDownload = downloadGroupInfo.downloadsInfo[runningDownloadIndex];
            callback.onProgress(downloadGroupInfo, downloadGroupInfo.downloadsInfo[runningDownloadIndex], percentageTotalProgress, 100, true, false);
            unpackZip(finishedDownload.destinationPath, finishedDownload.name, new UnpackListener() {
                @Override
                public void onSuccess(String topInternalFolder) {
                    downloadGroupInfo.downloadsInfo[runningDownloadIndex].setUnzipped(true);
                    downloadGroupInfo.downloadsInfo[runningDownloadIndex].setInternalFolder(topInternalFolder);
                    if (finishedDownload.shouldTestIntegrity()) {
                        testRunningDownloadIntegrity(percentageTotalProgress, topInternalFolder);
                    } else {
                        startNextDownload();
                    }
                }

                @Override
                public void onFailure() {
                    int runningDownloadIndex = downloadGroupInfo.getRunningDownloadIndex();
                    if (runningDownloadIndex >= 0) {
                        downloadGroupInfo.downloadsInfo[runningDownloadIndex].setCurrentError(UNZIP_FAILED);
                    }
                    downloadGroupInfo.setRunningDownloadIndex(-1);
                    downloadsStarted = false;
                    callback.onError(downloadGroupInfo, finishedDownload, UNZIP_FAILED);
                }
            });
        }
    }

    private void testRunningDownloadIntegrity(int percentageTotalProgress, @Nullable String internalFolder) {
        int runningDownloadIndex = downloadGroupInfo.getRunningDownloadIndex();
        if(runningDownloadIndex != -1) {
            downloadGroupInfo.getRunningDownload().setCurrentError(-1);
            DownloadInfo finishedDownload = downloadGroupInfo.downloadsInfo[runningDownloadIndex];
            callback.onProgress(downloadGroupInfo, downloadGroupInfo.downloadsInfo[runningDownloadIndex], percentageTotalProgress, 100, false, true);
            final int generation = stopGeneration;
            NeuralNetworkApi.InitListener listener = new NeuralNetworkApi.InitListener() {
                @Override
                public void onInitializationFinished() {
                    mainHandler.post(() -> {
                        if (generation != stopGeneration) return;   // paused or cancelled meanwhile: no next download
                        testIntegrityThread = null;
                        downloadGroupInfo.downloadsInfo[runningDownloadIndex].setIntegrityTested(true);
                        callback.onIntegrityTestCompleted(downloadGroupInfo, downloadGroupInfo.downloadsInfo[runningDownloadIndex]);
                        startNextDownload();
                    });
                }

                @Override
                public void onError(int[] reasons, long value) {
                    mainHandler.post(() -> {
                        if (generation != stopGeneration) return;   // paused or cancelled meanwhile
                        testIntegrityThread = null;
                        int runningDownloadIndex1 = downloadGroupInfo.getRunningDownloadIndex();
                        if (runningDownloadIndex1 >= 0) {
                            downloadGroupInfo.downloadsInfo[runningDownloadIndex1].setCurrentError(INTEGRITY_CHECK_FAILED);
                        }
                        downloadGroupInfo.setRunningDownloadIndex(-1);
                        downloadsStarted = false;
                        callback.onError(downloadGroupInfo, finishedDownload, INTEGRITY_CHECK_FAILED);
                    });
                }
            };
            if (internalFolder == null && !finishedDownload.shouldUnzip()) {  //it is null only when we downloaded a file, not a .zip folder
                testIntegrityThread = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        NeuralNetworkApi.testModelIntegrity(finishedDownload.getDestinationCompletePath(), listener);
                    }
                });
                testIntegrityThread.start();
            } else if (internalFolder != null && finishedDownload.shouldUnzip) {  //if it is not null it means that we should test the models inside the top folder of an extracted .zip file
                testIntegrityThread = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        String folderPath;
                        if (!internalFolder.isEmpty()) {
                            folderPath = finishedDownload.getDestinationPath() + "/" + internalFolder + "/";
                        } else {
                            folderPath = finishedDownload.getDestinationPath();
                        }
                        NeuralNetworkApi.testFolderIntegrity(folderPath, listener);
                    }
                });
                testIntegrityThread.start();
            } else {
                listener.onError(new int[]{GENERAL_ERROR}, 0);
            }
        }
    }

    private void startNextDownload(){
        int runningDownloadIndex = downloadGroupInfo.getRunningDownloadIndex();
        if (runningDownloadIndex < 0) return;   //paused or cancelled meanwhile: nothing is running, nothing comes next
        //the next download is the next one not yet complete (a resumed group can have complete items after an
        //incomplete one, e.g. Whisper files registered by the migration); the group is complete only when all are
        int next = -1;
        DownloadInfo[] all = downloadGroupInfo.downloadsInfo;
        for (int i = runningDownloadIndex + 1; i < all.length && next == -1; i++) if (!all[i].isAllCompleted()) next = i;
        for (int i = 0; i < runningDownloadIndex && next == -1; i++) if (!all[i].isAllCompleted()) next = i;
        if (next != -1) {
            //we start the next download and notify the end of the current one
            lastDownloadSuccessIndex = runningDownloadIndex;
            callback.onCompleted(downloadGroupInfo, downloadGroupInfo.downloadsInfo[runningDownloadIndex]);
            startDownload(next);
        } else {
            //we notify the end of all downloads
            downloadGroupInfo.setAllDownloadCompleted(true);
            callback.onAllCompleted(downloadGroupInfo);
        }
    }

    private int calculateTotalProgress(int lastDownloadSuccessIndex, long downloadedKb) {
        if(lastDownloadSuccessIndex <= downloadGroupInfo.downloadsInfo.length-1) {
            double totalSize = 0;
            for (DownloadInfo downloadInfo : downloadGroupInfo.downloadsInfo) {
                totalSize = totalSize + downloadInfo.getSize();
            }
            if (totalSize <= 0) return 0;   //magi.214: sizes not known (a division by 0 gave Integer.MAX_VALUE)
            int baseProgress = 0;
            double baseSize = 0;
            for (int i = 0; i <= lastDownloadSuccessIndex; i++) {
                baseSize = baseSize + downloadGroupInfo.downloadsInfo[i].getSize();
            }
            baseProgress = (int) ((baseSize * 100) / totalSize);
            int currentProgress = (int) (((downloadedKb) * 100) / totalSize);
            return baseProgress + currentProgress;
        }else{
            return 100;
        }
    }

    private int calculateProgress(int downloadIndex, long downloadedKb){
        if(downloadIndex >= 0 && downloadIndex < downloadGroupInfo.downloadsInfo.length) {
            double totalSizeKb = downloadGroupInfo.downloadsInfo[downloadIndex].getSize();
            if (totalSizeKb <= 0) return 0;   //magi.214
            return (int) ((downloadedKb * 100) / totalSizeKb);
        }else{
            return 0;
        }
    }

    /** marker in an extracted folder while its unpack is not finished (see Recognizer.ensureNeModel) */
    public static final String UNPACKING = ".unpacking";

    /** true when the file already holds this zip entry: same size and same CRC-32 (size alone is not enough) */
    static boolean sameAsEntry(File f, ZipEntry ze) {
        if (ze.getSize() < 0 || ze.getCrc() < 0 || f.length() != ze.getSize()) return false;
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        byte[] buf = new byte[1 << 16];
        try (InputStream in = new java.io.FileInputStream(f)) {
            int n;
            while ((n = in.read(buf)) > 0) crc.update(buf, 0, n);
        } catch (IOException e) {
            return false;
        }
        return crc.getValue() == ze.getCrc();
    }

    private void unpackZip(String path, String zipname, UnpackListener listener) {
        if(unzipThread == null) {
            final int startGeneration;
            synchronized (installLock) { startGeneration = installGeneration; }
            final int stopGenerationAtStart = stopGeneration;   //a pause / cancel after this makes the result below stale
            unzipThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    boolean success = true;
                    Path zipPath = Paths.get(path, zipname);   //magi.212: with or without a trailing separator on path
                    String topFolder = null;

                    if (new File(zipPath.toString()).exists()) {   //if the zip file is not present, very likely it has been deleted after the unzip and there has been some error in updating the status, so we consider the unpack successful.

                        // Using try-with-resources ensures streams close safely even on early exit
                        try (InputStream is = Files.newInputStream(zipPath);
                             ZipInputStream zis = new ZipInputStream(new BufferedInputStream(is))) {

                            ZipEntry ze;
                            byte[] buffer = new byte[1 << 16];   //magi.212: 64 KB (1 KB meant ~1.7 million reads for the 1.7 GB model)
                            int count;

                            while ((ze = zis.getNextEntry()) != null) {
                                // Check for interrupt in the outer loop
                                if (Thread.currentThread().isInterrupted()) {
                                    success = false;
                                    break;
                                }

                                String filename = ze.getName();

                                if (topFolder == null && filename.contains("/")) {
                                    topFolder = filename.substring(0, filename.indexOf("/"));
                                    //while this file exists the folder mixes two versions (a newer zip over an
                                    //older one, stopped half way): Recognizer does not load it (UNPACKING)
                                    try {
                                        File top = ZipSafety.resolve(path, topFolder);
                                        ModelVersions.keep(top, zipname, zipPath.toFile().length(), new File(path).getUsableSpace());
                                        File mark = new File(top, UNPACKING);
                                        mark.getParentFile().mkdirs();
                                        mark.createNewFile();
                                    } catch (IOException e) {
                                        e.printStackTrace();
                                    }
                                }

                                File destFile;
                                try {
                                    destFile = ZipSafety.resolve(path, filename);   //Zip Slip protection
                                } catch (IOException unsafe) {
                                    unsafe.printStackTrace();
                                    success = false;
                                    break;
                                }

                                // --- RESUME LOGIC ---
                                // If the final destination file/folder already exists, it was successfully
                                // completely extracted in a previous run. We can safely skip it.
                                // Only a file with the entry's size and CRC counts as extracted: a newer zip that
                                // unpacks into the same folder (Whisper_ne_v3.zip over v2) must replace the older
                                // files, and v2 / v3 have encoders of exactly the same size.
                                if (destFile.exists() && (ze.isDirectory() || sameAsEntry(destFile, ze))) {
                                    zis.closeEntry();
                                    continue;
                                }

                                // Need to create directories if not exists, or
                                // it will generate an Exception...
                                if (ze.isDirectory()) {
                                    destFile.mkdirs();
                                    zis.closeEntry();
                                    continue;
                                } else if (destFile.getParentFile() != null) {
                                    // in the case the zip file does not indicate its internal folders as entries but only the files with the internal folders as path,
                                    // in this way we create recursively all the missing folders in the file path
                                    destFile.getParentFile().mkdirs();
                                }

                                // --- ATOMIC WRITE LOGIC ---
                                // Write to a temporary file first
                                File tmpFile = new File(destFile.getPath() + ".tmp");
                                boolean fileComplete = true;

                                try (FileOutputStream fout = new FileOutputStream(tmpFile)) {
                                    while ((count = zis.read(buffer)) != -1) {
                                        // Check for interrupt in the inner byte loop for immediate response
                                        if (Thread.currentThread().isInterrupted()) {
                                            fileComplete = false;
                                            break;
                                        }
                                        fout.write(buffer, 0, count);
                                    }
                                } catch (IOException writeFailed) {
                                    tmpFile.delete();   //magi.212: a full disk left a large .tmp behind
                                    throw writeFailed;
                                }

                                if (!fileComplete) {
                                    // Thread was interrupted mid-file.
                                    // Clean up the incomplete temp file and halt extraction.
                                    tmpFile.delete();
                                    success = false;
                                    break;
                                }

                                // File is completely unzipped! Rename .tmp to the final filename.
                                if (!tmpFile.renameTo(destFile)) {
                                    tmpFile.delete();
                                    success = false;
                                    break;
                                }
                                zis.closeEntry();
                            }

                        } catch (IOException e) {
                            e.printStackTrace();
                            success = false;
                        }

                        // If we stopped due to an interrupt, exit without deleting the zip or calling listeners;
                        // the field is cleared so that a resume can start the extraction again (it stayed set)
                        if (Thread.currentThread().isInterrupted()) {
                            //a cancel (not a pause, which resumes from these files) removes what was extracted: the
                            //folder is not recorded in DownloadInfo until the end, so deleteDownloadedFiles cannot find
                            //it. Done here, after this thread stopped writing, so the delete does not race the extraction.
                            boolean cancelled;
                            synchronized (installLock) { cancelled = installGeneration != startGeneration; }
                            if (cancelled && topFolder != null && !topFolder.isEmpty()) {
                                try {
                                    File extracted = ZipSafety.resolve(path, topFolder);
                                    FileUtils.deleteDirectory(extracted);
                                    ModelVersions.restore(extracted);
                                } catch (IOException e) {
                                    e.printStackTrace();
                                }
                            }
                            final Thread self = Thread.currentThread();
                            mainHandler.post(() -> { if (unzipThread == self) unzipThread = null; });
                            return;
                        }

                        if (success && topFolder != null && !topFolder.isEmpty()) {
                            try {
                                File top = ZipSafety.resolve(path, topFolder);
                                ModelVersions.unpacked(top, zipname);
                                Files.deleteIfExists(new File(top, UNPACKING).toPath());
                            } catch (IOException e) {
                                e.printStackTrace();
                                success = false;
                            }
                        }
                        if (success) {
                            try {
                                Files.delete(zipPath);
                            } catch (IOException e) {
                                e.printStackTrace();
                                success = false;
                            }
                        }
                    }

                    if (topFolder == null) topFolder = "";

                    //the result is posted to the main thread; a pause or cancel handled before it runs (it set the running
                    //index to -1) makes it stale: it must not move on to the next download (that indexed downloadsInfo[-1])
                    final Thread self = Thread.currentThread();
                    final boolean ok = success;
                    String finalTopFolder = topFolder;
                    mainHandler.post(() -> {
                        if (unzipThread == self) unzipThread = null;
                        if (stopGeneration != stopGenerationAtStart || listener == null) return;
                        if (ok) listener.onSuccess(finalTopFolder); else listener.onFailure();
                    });
                }
            });
            unzipThread.start();
        }
    }

    public abstract static class ClientCallback {
        public abstract void onProgress(DownloadGroupInfo downloadGroup, DownloadInfo download, int totalProgress, int progress, boolean unzipping, boolean testingIntegrity);
        public void onDownloadCompleted(DownloadGroupInfo downloadGroup, DownloadInfo download){}
        public void onUnzippingCompleted(DownloadGroupInfo downloadGroup, DownloadInfo download){}
        public void onIntegrityTestCompleted(DownloadGroupInfo downloadGroup, DownloadInfo download){}
        public abstract void onCompleted(DownloadGroupInfo downloadGroup, DownloadInfo download);
        public abstract void onAllCompleted(DownloadGroupInfo downloadGroup);
        public abstract void onError(DownloadGroupInfo downloadGroup, DownloadInfo download, int reason);
    }

    public abstract static class UnpackListener {
        public abstract void onSuccess(String topInternalFolder);
        public abstract void onFailure();
    }

    public static class DownloadError {
        public DownloadInfo downloadInfo;
        public int reason;

        public DownloadError(DownloadInfo downloadInfo, int reason) {
            this.downloadInfo = downloadInfo;
            this.reason = reason;
        }
    }
}

