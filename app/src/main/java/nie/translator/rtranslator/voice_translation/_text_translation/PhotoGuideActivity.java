package nie.translator.rtranslator.voice_translation._text_translation;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureFailure;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaActionSound;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import android.util.Size;
import android.view.OrientationEventListener;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.nio.ByteBuffer;
import java.util.Arrays;

import nie.translator.rtranslator.R;

/**
 * Setting photoGuide (trial, off; without it the phone's camera app takes the photo, as before): the app's own camera for
 * the camera translation. It says what PhotoGuide sees (slanted lines, text cut by an edge, the stripes of a screen); with
 * photoAutoShutter it takes the photo itself once all is right. The shutter button always works. The photo goes to
 * PhotoReader's file, as one of the camera app does; nothing is saved in the gallery.
 */
public class PhotoGuideActivity extends Activity implements SurfaceHolder.Callback {
    /** the user wants the phone's camera app instead, or this one could not be opened */
    public static final int RESULT_PHONE_CAMERA = RESULT_FIRST_USER;
    /** between two looks at the picture */
    private static final long LOOK_EVERY_MS = 100;
    private static final long FOCUS_WAIT_MS = 1200, PHOTO_WAIT_MS = 6000;

    private CameraManager manager;
    private String cameraId;
    private int sensor = 90;
    private boolean canFocus;
    private Size previewSize, lookSize, photoSize;

    private SurfaceView preview;
    private PhotoGuideView marks;
    private TextView words;
    private Button auto;
    private SharedPreferences prefs;
    private OrientationEventListener orientation;
    private MediaActionSound sound;
    private volatile int held = 0;
    private volatile boolean automatic;
    private boolean resumed, surfaceReady;
    private Shooting shooting;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        manager = getSystemService(CameraManager.class);
        try {
            if (!chooseCamera()) { usePhoneCamera("no camera that fits"); return; }
        } catch (CameraAccessException | RuntimeException e) {
            usePhoneCamera(e.getClass().getSimpleName());
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_photo_guide);
        View root = findViewById(R.id.photoGuideRoot);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsets.CONSUMED;
        });
        preview = findViewById(R.id.photoGuidePreview);
        marks = findViewById(R.id.photoGuideMarks);
        words = findViewById(R.id.photoGuideWords);
        auto = findViewById(R.id.photoGuideAuto);
        prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(this);
        automatic = prefs.getBoolean(PhotoGuide.KEY_AUTO, false);
        showAutomatic();
        auto.setOnClickListener(v -> {
            automatic = !automatic;
            prefs.edit().putBoolean(PhotoGuide.KEY_AUTO, automatic).apply();
            showAutomatic();
        });
        findViewById(R.id.photoGuideClose).setOnClickListener(v -> finish());
        findViewById(R.id.photoGuidePhone).setOnClickListener(v -> usePhoneCamera("asked for"));
        findViewById(R.id.photoGuideShutter).setOnClickListener(v -> { if (shooting != null) shooting.shoot(false); });
        View frame = findViewById(R.id.photoGuideFrame);
        frame.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> { if (r - l != or - ol || b - t != ob - ot) v.post(this::fitPreview); });
        words.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> placeWords());
        preview.getHolder().setFixedSize(previewSize.getWidth(), previewSize.getHeight());
        preview.getHolder().addCallback(this);
        sound = new MediaActionSound();
        sound.load(MediaActionSound.SHUTTER_CLICK);
        orientation = new OrientationEventListener(this) {
            @Override public void onOrientationChanged(int degrees) {
                int now = PhotoGuide.held(degrees, held);
                if (now == held) return;
                held = now;
                placeWords();
            }
        };
    }

    /** the main camera at the back, and the sizes: all of the shape 4:3, so that the edges are the same in all of them */
    private boolean chooseCamera() throws CameraAccessException {
        for (String id : manager.getCameraIdList()) {
            CameraCharacteristics c = manager.getCameraCharacteristics(id);
            Integer facing = c.get(CameraCharacteristics.LENS_FACING), turned = c.get(CameraCharacteristics.SENSOR_ORIENTATION);
            StreamConfigurationMap map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (facing == null || facing != CameraMetadata.LENS_FACING_BACK || turned == null || map == null) continue;
            previewSize = size(map.getOutputSizes(SurfaceHolder.class), 1920);
            lookSize = size(map.getOutputSizes(ImageFormat.YUV_420_888), 640);
            photoSize = size(map.getOutputSizes(ImageFormat.JPEG), Integer.MAX_VALUE);
            if (previewSize == null || lookSize == null || photoSize == null) continue;
            cameraId = id;
            sensor = turned;
            int[] modes = c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
            canFocus = modes != null && Arrays.stream(modes).anyMatch(m -> m == CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            return true;
        }
        return false;
    }

    /** the largest 4:3 size not wider than {@code most} */
    private static Size size(Size[] sizes, int most) {
        Size best = null;
        if (sizes != null) for (Size s : sizes) {
            if (s.getWidth() > most || Math.abs(s.getWidth() * 3 - s.getHeight() * 4) > s.getWidth() / 20) continue;
            if (best == null || s.getWidth() > best.getWidth()) best = s;
        }
        return best;
    }

    private void usePhoneCamera(String why) {
        Log.i("photo", "guide: the phone's camera app instead: " + why);
        setResult(RESULT_PHONE_CAMERA);
        finish();
    }

    // ----- the screen -----

    private void showAutomatic() {
        auto.setText(automatic ? R.string.photo_guide_auto_on : R.string.photo_guide_auto_off);
    }

    /** the whole picture is shown, nothing of it hidden: what is cut on the screen is cut in the photo */
    private void fitPreview() {
        View frame = findViewById(R.id.photoGuideFrame);
        boolean side = sensor % 180 != 0;
        int w = side ? previewSize.getHeight() : previewSize.getWidth(), h = side ? previewSize.getWidth() : previewSize.getHeight();
        float scale = Math.min(frame.getWidth() / (float) w, frame.getHeight() / (float) h);
        if (scale <= 0) return;
        for (View v : new View[]{preview, marks}) {
            ViewGroup.LayoutParams p = v.getLayoutParams();
            p.width = Math.round(w * scale);
            p.height = Math.round(h * scale);
            v.setLayoutParams(p);
        }
        placeWords();
    }

    /** the words stand upright for the reader, at the upper edge of the picture as the phone is held */
    private void placeWords() {
        FrameLayout frame = findViewById(R.id.photoGuideFrame);
        float room = 12 * getResources().getDisplayMetrics().density, half = words.getHeight() / 2f;
        words.setRotation(held == 270 ? 90 : -held);
        words.setTranslationX(held == 90 ? -(frame.getWidth() / 2f - half - room) : held == 270 ? frame.getWidth() / 2f - half - room : 0);
        words.setTranslationY(held == 0 ? -(frame.getHeight() / 2f - half - room) : held == 180 ? frame.getHeight() / 2f - half - room : 0);
    }

    private void showLook(PhotoGuide.Look look, PhotoGuide.Advice advice, int held) {
        marks.show(look, advice, held);
        int text;
        switch (advice) {
            case NO_TEXT: text = R.string.photo_guide_no_text; break;
            case TILTED: text = look.tilt > 0 ? R.string.photo_guide_turn_right : R.string.photo_guide_turn_left; break;
            case CUT: text = R.string.photo_guide_cut; break;
            case STRIPES: text = R.string.photo_guide_stripes; break;
            case MOVING: text = R.string.photo_guide_moving; break;
            default: text = automatic ? R.string.photo_guide_good_auto : R.string.photo_guide_good;
        }
        say(text);
    }

    private void say(int text) {
        String s = getString(text);
        if (!s.contentEquals(words.getText())) words.setText(s);   //TalkBack reads a new text only
    }

    // ----- life -----

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (orientation != null && orientation.canDetectOrientation()) orientation.enable();
        start();
    }

    @Override
    protected void onPause() {
        resumed = false;
        if (orientation != null) orientation.disable();
        stop();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (sound != null) sound.release();
        super.onDestroy();
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {}

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        surfaceReady = width == previewSize.getWidth() && height == previewSize.getHeight();
        start();
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceReady = false;
        stop();
    }

    private void start() {
        if (!resumed || !surfaceReady || shooting != null || isFinishing()) return;
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            finish();   //taken back in the system settings; asked for again at the next photo
            return;
        }
        shooting = new Shooting();
        shooting.open();
    }

    private void stop() {
        if (shooting != null) shooting.close();
        shooting = null;
    }

    /** The camera from one onResume to the next onPause. All of its state is used on its own thread only. */
    private final class Shooting {
        private final HandlerThread thread = new HandlerThread("photoGuide");
        private final Handler handler;
        private final PhotoGuide.Steady steady = new PhotoGuide.Steady();
        private PhotoGuide.AutoShot autoShot = new PhotoGuide.AutoShot();
        private ImageReader looks, photos;
        private CameraDevice device;
        private CameraCaptureSession session;
        private CaptureRequest.Builder request;
        private PhotoGuide.Look last;
        private long lastLookAt;
        private byte[] bytes;
        private boolean closed, opening, inFocus, taking, waitsForFocus;

        Shooting() {
            thread.start();
            handler = new Handler(thread.getLooper());
        }

        void open() {
            handler.post(() -> {
                try {
                    looks = ImageReader.newInstance(lookSize.getWidth(), lookSize.getHeight(), ImageFormat.YUV_420_888, 2);
                    looks.setOnImageAvailableListener(this::onLook, handler);
                    photos = ImageReader.newInstance(photoSize.getWidth(), photoSize.getHeight(), ImageFormat.JPEG, 1);
                    photos.setOnImageAvailableListener(this::onPhoto, handler);
                    opening = true;
                    manager.openCamera(cameraId, new CameraDevice.StateCallback() {
                        @Override public void onOpened(CameraDevice d) {
                            opening = false;
                            if (closed) { d.close(); thread.quitSafely(); return; }
                            device = d;
                            startPreview();
                        }
                        @Override public void onDisconnected(CameraDevice d) { lost(d, "another app has the camera"); }
                        @Override public void onError(CameraDevice d, int error) { lost(d, "error " + error); }
                    }, handler);
                } catch (CameraAccessException | RuntimeException e) {   //SecurityException too
                    opening = false;
                    failed(e.getClass().getSimpleName());
                }
            });
        }

        void close() {
            handler.post(() -> {
                closed = true;
                if (session != null) session.close();
                if (device != null) device.close();
                if (looks != null) looks.close();
                if (photos != null) photos.close();
                if (!opening) thread.quitSafely();   //else the camera comes yet, and is closed then
            });
        }

        private void lost(CameraDevice d, String why) {
            opening = false;
            d.close();
            if (closed) thread.quitSafely();
            else failed(why);
        }

        private void failed(String why) {
            if (closed) return;
            runOnUiThread(() -> { if (shooting == this && !isFinishing()) usePhoneCamera(why); });
        }

        private void startPreview() {
            try {
                request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                request.addTarget(preview.getHolder().getSurface());
                request.addTarget(looks.getSurface());
                if (canFocus) request.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                device.createCaptureSession(new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                        Arrays.asList(new OutputConfiguration(preview.getHolder().getSurface()), new OutputConfiguration(looks.getSurface()), new OutputConfiguration(photos.getSurface())),
                        r -> { if (thread.isAlive()) handler.post(r); }, new CameraCaptureSession.StateCallback() {
                            @Override public void onConfigured(CameraCaptureSession s) {
                                if (closed) return;
                                session = s;
                                try {
                                    s.setRepeatingRequest(request.build(), focus, handler);
                                } catch (CameraAccessException | RuntimeException e) {
                                    failed(e.getClass().getSimpleName());
                                }
                            }
                            @Override public void onConfigureFailed(CameraCaptureSession s) { failed("not configured"); }
                        }));
            } catch (CameraAccessException | RuntimeException e) {
                failed(e.getClass().getSimpleName());
            }
        }

        private final CameraCaptureSession.CaptureCallback focus = new CameraCaptureSession.CaptureCallback() {
            @Override
            public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest r, TotalCaptureResult result) {
                Integer af = result.get(CaptureResult.CONTROL_AF_STATE);
                boolean locked = af != null && (af == CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED || af == CameraMetadata.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED);
                inFocus = !canFocus || af != null && (af == CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED || af == CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED);
                if (waitsForFocus && (inFocus || locked)) take();
            }
        };

        private void onLook(ImageReader reader) {
            if (closed) return;
            try (Image image = reader.acquireLatestImage()) {
                long now = SystemClock.elapsedRealtime();
                if (image == null || taking || now - lastLookAt < LOOK_EVERY_MS) return;
                lastLookAt = now;
                Image.Plane y = image.getPlanes()[0];
                ByteBuffer b = y.getBuffer();
                if (bytes == null || bytes.length < b.remaining()) bytes = new byte[b.remaining()];
                b.get(bytes, 0, b.remaining());
                final int way = held;
                PhotoGuide.Look look = PhotoGuide.look(bytes, image.getWidth(), image.getHeight(), y.getRowStride(), PhotoGuide.turn(sensor, way), last);
                last = look;
                PhotoGuide.Advice advice = steady.after(look.advice());
                runOnUiThread(() -> { if (shooting == this) showLook(look, advice, way); });
                if (!automatic) autoShot = new PhotoGuide.AutoShot();
                else if (autoShot.after(now, look, inFocus)) shootNow(true);
            }
        }

        void shoot(boolean byItself) { handler.post(() -> shootNow(byItself)); }

        private void shootNow(boolean byItself) {
            if (closed || session == null || taking) return;
            taking = true;
            Log.i("photo", "guide: auto=" + byItself + " focus=" + inFocus + " " + (last == null ? "no look" : last.toString()));
            runOnUiThread(() -> { if (shooting == this) say(R.string.photo_guide_taking); });
            if (inFocus) { take(); return; }
            try {   //the button before the picture is sharp: a moment for the focus, then in any case
                waitsForFocus = true;
                request.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START);
                session.capture(request.build(), focus, handler);
                request.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE);
                handler.postDelayed(() -> { if (waitsForFocus) take(); }, FOCUS_WAIT_MS);
            } catch (CameraAccessException | RuntimeException e) {
                notTaken(e.getClass().getSimpleName());
            }
        }

        private void take() {
            waitsForFocus = false;
            if (closed) return;
            try {
                CaptureRequest.Builder still = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                still.addTarget(photos.getSurface());
                if (canFocus) still.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                still.set(CaptureRequest.JPEG_ORIENTATION, PhotoGuide.turn(sensor, held));
                still.set(CaptureRequest.JPEG_QUALITY, (byte) 95);
                session.capture(still.build(), new CameraCaptureSession.CaptureCallback() {
                    @Override public void onCaptureStarted(CameraCaptureSession s, CaptureRequest r, long at, long frame) {
                        runOnUiThread(() -> { if (shooting == Shooting.this) sound.play(MediaActionSound.SHUTTER_CLICK); });
                    }
                    @Override public void onCaptureFailed(CameraCaptureSession s, CaptureRequest r, CaptureFailure f) { notTaken("failure " + f.getReason()); }
                }, handler);
                handler.postDelayed(late, PHOTO_WAIT_MS);
            } catch (CameraAccessException | RuntimeException e) {
                notTaken(e.getClass().getSimpleName());
            }
        }

        private final Runnable late = () -> notTaken("no picture came");

        private void notTaken(String why) {
            handler.removeCallbacks(late);
            if (closed || !taking) return;
            Log.w("photo", "guide: not taken: " + why);
            taking = waitsForFocus = false;
            autoShot = new PhotoGuide.AutoShot();
            if (canFocus && session != null) try {   //the trigger of shootNow holds the focus where it was until it is cancelled
                request.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_CANCEL);
                session.capture(request.build(), focus, handler);
            } catch (CameraAccessException | RuntimeException e) {
                Log.w("photo", "guide: focus not released: " + e.getClass().getSimpleName());
            } finally {
                request.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE);
            }
            runOnUiThread(() -> { if (shooting == this) Toast.makeText(PhotoGuideActivity.this, R.string.photo_guide_failed, Toast.LENGTH_LONG).show(); });
        }

        private void onPhoto(ImageReader reader) {
            if (closed) return;
            handler.removeCallbacks(late);
            boolean kept;
            try (Image image = reader.acquireNextImage()) {
                if (image == null) return;
                kept = PhotoReader.put(getApplicationContext(), image.getPlanes()[0].getBuffer());
            }
            if (!kept) { notTaken("not written"); return; }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                setResult(RESULT_OK);
                finish();
            });
        }
    }
}
