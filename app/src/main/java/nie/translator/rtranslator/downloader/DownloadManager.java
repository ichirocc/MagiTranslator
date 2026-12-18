// Modified for MagiTranslator by the MagiTranslator contributors (2026); the changes are in the git history.
package nie.translator.rtranslator.downloader;

import static android.content.Context.BIND_ABOVE_CLIENT;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.util.ArrayList;

import nie.translator.rtranslator.tools.DownloaderTools;

public class DownloadManager implements ServiceConnection {
    private final Context context;
    @Nullable
    private Callback callback;
    @Nullable
    private DownloaderService downloaderService;
    private final Downloader.ClientCallback serviceCallback;
    private ArrayList<DownloadGroupInfo> downloadsToStart = new ArrayList<>();
    private boolean shouldStartAllDownloads = false;
    private Handler mainHandler;


    public DownloadManager(Context context) {
        this.context = context;
        this.mainHandler = new android.os.Handler(Looper.getMainLooper());
        this.serviceCallback = new Downloader.ClientCallback() {
            @Override
            public void onProgress(DownloadGroupInfo downloadGroup, DownloadInfo download, int totalProgress, int progress, boolean unzipping, boolean testingIntegrity) {
                mainHandler.post(() -> {
                    if(callback != null) callback.onProgress(downloadGroup, download, totalProgress, progress, unzipping, testingIntegrity);
                });
            }

            @Override
            public void onCompleted(DownloadGroupInfo downloadGroup, DownloadInfo download) {
                mainHandler.post(() -> {
                    if(callback != null) callback.onCompleted(downloadGroup, download);
                });
            }

            @Override
            public void onAllCompleted(DownloadGroupInfo downloadGroup) {
                mainHandler.post(() -> {
                    if(callback != null) callback.onAllCompleted(downloadGroup);
                });
            }

            @Override
            public void onError(DownloadGroupInfo downloadGroup, DownloadInfo download, int reason) {
                mainHandler.post(() -> {
                    if(callback != null) callback.onError(downloadGroup, download, reason);
                });
            }
        };
    }

    /**
     * This method will start the download service (if there are downloads to resume) and resume all the unfinished downloads
     */
    public boolean subscribeAndResumeDownload(@Nullable Callback callback) {
        if(this.callback == null) {
            this.callback = callback;
            unbindAfterHandover = false;   //magi.389: back before the pending handover: keep the bind
            boolean shouldStartService = areDownloadsRunning(true);
            if(shouldStartService) {
                startAndBindService();
                return true;
            }
        }
        return false;
    }

    public void unsubscribe() {
        if(callback != null) {
            //magi.389: a download asked for before the service connected is not yet saved anywhere: unbinding now
            //(magi.387) dropped it. Keep the bind until onServiceConnected hands it over, then unbind there
            if (downloaderService == null && bound && (!downloadsToStart.isEmpty() || shouldStartAllDownloads)) {
                unbindAfterHandover = true;
                this.callback = null;
                return;
            }
            if (downloaderService != null) {
                downloaderService.unregisterClient(serviceCallback);
            }
            boolean shouldStopService = !areDownloadsRunning(false);
            if(shouldStopService) {
                stopAndUnbindService();
            }else{
                //we just unbind from the service (magi.212: not bound here: nothing to unbind, no exception)
                try { context.unbindService(this); } catch (IllegalArgumentException notBound) { Log.d("bind download", "not bound"); }
                bound = false;
                downloaderService = null;
            }
            this.callback = null;
        }
    }

    public void startDownload(DownloadGroupInfo downloadGroup){
        DownloadGroupInfo downloadGroupCopy = downloadGroup.clone();
        if(downloaderService == null && !downloadsToStart.contains(downloadGroup)){
            downloadsToStart.add(downloadGroupCopy);
            //magi.212: also when the service already runs (started by another screen): this manager must bind to hand
            //the download over (it waited for a bind that never came); binding twice with one connection is one bind
            startAndBindService();
        }else if(downloaderService != null) {
            downloaderService.startDownload(downloadGroupCopy);
        }
    }

    public boolean pauseDownload(DownloadGroupInfo downloadGroup){
        if(downloaderService != null) {
            downloaderService.pauseDownload(downloadGroup);
            return true;
        }
        return false;
    }

    public boolean cancelDownload(DownloadGroupInfo downloadGroup){
        if(downloaderService != null) {
            downloaderService.cancelDownload(downloadGroup);
            return true;
        }else{
            ArrayList<DownloadGroupInfo> savedDownloadStatus = getSavedDownloadStatus();
            int index = savedDownloadStatus.indexOf(downloadGroup);
            if(index != -1) {
                // we delete the already downloaded files of this group of download
                DownloaderTools.deleteDownloadedFiles(savedDownloadStatus.get(index));
                // we delete the download status from the preferences
                DownloaderTools.deleteDownloadGroupInfoPreference(context, savedDownloadStatus.get(index));
                return true;   //magi.214: deleted here (it said false)
            }
        }
        return false;
    }

    public boolean startAllDownloads() {
        if(downloaderService == null && !shouldStartAllDownloads){
            shouldStartAllDownloads = true;
            startAndBindService();   //magi.212: as startDownload
        } else if(downloaderService != null) {
            downloaderService.startAllDownloads();
            return true;
        }
        return false;
    }

    public boolean pauseAllDownloads() {
        if(downloaderService != null) {
            downloaderService.pauseAllDownloads();
            return true;
        }
        return false;
    }

    public boolean cancelAllDownloads() {
        if(downloaderService != null) {
            downloaderService.cancelAllDownloads();
            return true;
        }
        return false;
    }

    public ArrayList<DownloadGroupInfo> getDownloadsStatus() {
        if (downloaderService != null) {
            ArrayList<DownloadGroupInfo> serviceDownloadStatus = downloaderService.getDownloadsStatus();  //this contains the status of only the incompleted downloads
            ArrayList<DownloadGroupInfo> savedDownloadStatus = getSavedDownloadStatus();    //this contains the status of all the downloads, even the completed ones
            //we add the completed downloads status to the status of the running downloads from the service
            for(DownloadGroupInfo savedDownloadGroup: savedDownloadStatus){
                if(!serviceDownloadStatus.contains(savedDownloadGroup)){
                    serviceDownloadStatus.add(savedDownloadGroup);
                }
            }
            return serviceDownloadStatus;
        }
        return null;
    }

    public ArrayList<DownloadGroupInfo> getSavedDownloadStatus(){
        return getSavedDownloadStatus(context);
    }

    public static ArrayList<DownloadGroupInfo> getSavedDownloadStatus(Context context){
        SharedPreferences sharedPreferences = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        String downloadsStatusString = sharedPreferences.getString("downloadsStatus", "");
        if (!downloadsStatusString.isEmpty()) {
            //we check if there are unfinished downloads that are not paused (or also paused ones if includePaused is true)
            Gson gson = new Gson();
            //magi.212: a broken or "null" saved value gives an empty list (callers iterate it; null and the
            //JsonSyntaxException crashed them)
            try {
                ArrayList<DownloadGroupInfo> list = gson.fromJson(downloadsStatusString, new TypeToken<ArrayList<DownloadGroupInfo>>() {}.getType());
                if (list != null) return list;
            } catch (RuntimeException e) {
                Log.w("downloads", "saved download status unreadable: " + e.getClass().getSimpleName());
            }
        }
        return new ArrayList<>();
    }

    public boolean checkDownloadCompleted(DownloadGroupInfo downloadGroupInfo){
        boolean found = false;
        for(DownloadGroupInfo downloadGroupInfoItem : getSavedDownloadStatus()){
            if(downloadGroupInfoItem.equals(downloadGroupInfo)){
                if(downloadGroupInfoItem.isAllDownloadCompleted()){
                    found = true;
                }
                break;
            }
        }
        return found;
    }

    private boolean bound = false;
    private boolean unbindAfterHandover = false;

    private void startAndBindService(){
        // start the service
        final Intent intent = new Intent(context, DownloaderService.class);
        context.startService(intent);
        //we bind to the service
        boolean result = context.bindService(new Intent(context, DownloaderService.class), this, BIND_ABOVE_CLIENT);
        bound = result;
        Log.d("bind download", result ? "success" : "failed");
    }

    private void stopAndUnbindService(){
        //magi.387: also when the screen leaves before onServiceConnected (bound, service not yet known): the bind and
        //the started service used to stay for good (the late connection registered a client, so it never stopped)
        if (downloaderService != null || bound) {
            //we unbind from the service
            try { context.unbindService(this); } catch (IllegalArgumentException notBound) { Log.d("bind download", "not bound"); }
            bound = false;
            downloaderService = null;
            // stop the service
            final Intent intent = new Intent(context, DownloaderService.class);
            context.stopService(intent);
        }
    }

    private boolean areDownloadsRunning(boolean includePaused){
        SharedPreferences sharedPreferences = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        String downloadsStatusString = sharedPreferences.getString("downloadsStatus", "");
        if (!downloadsStatusString.isEmpty()) {
            //we check if there are unfinished downloads that are not paused (or also paused ones if includePaused is true)
            Gson gson = new Gson();
            ArrayList<DownloadGroupInfo> downloadGroupInfos = gson.fromJson(downloadsStatusString, new TypeToken<ArrayList<DownloadGroupInfo>>() {}.getType());
            if (downloadGroupInfos != null) {
                for (DownloadGroupInfo groupInfo : downloadGroupInfos) {
                    if (!groupInfo.isAllDownloadCompleted() && (includePaused || groupInfo.getRunningDownloadIndex() != -1)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @Override
    public void onServiceConnected(ComponentName componentName, IBinder iBinder) {
        this.downloaderService = ((DownloaderService.LocalBinder) iBinder).getService();
        downloaderService.registerClient(serviceCallback);
        mainHandler.post(() -> {
            if(callback != null) callback.onServiceConnected();
        });
        for(DownloadGroupInfo downloadGroup: downloadsToStart) {
            downloaderService.startDownload(downloadGroup);
        }
        downloadsToStart.clear();
        if(shouldStartAllDownloads){
            downloaderService.startAllDownloads();
            shouldStartAllDownloads = false;
        }
        if (unbindAfterHandover) {   //magi.389: the screen left before the connection: hand over, then let go
            unbindAfterHandover = false;
            downloaderService.unregisterClient(serviceCallback);
            try { context.unbindService(this); } catch (IllegalArgumentException notBound) { Log.d("bind download", "not bound"); }
            bound = false;
            downloaderService = null;
        }
    }

    @Override
    public void onServiceDisconnected(ComponentName componentName) {
        this.downloaderService = null;
    }

    public static abstract class Callback extends Downloader.ClientCallback {
        public abstract void onServiceConnected();
    }
}
