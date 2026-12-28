package t.h;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.hardware.display.VirtualDisplay;
import android.media.*;
import android.media.projection.*;
import android.os.*;
import android.util.DisplayMetrics;
import android.view.*;
import android.widget.*;

public class Overlay extends Service {
  private final Handler ui = new Handler(Looper.getMainLooper());
  private WindowManager wm;
  private MediaProjection projection;
  private VirtualDisplay display;
  private ImageReader reader;
  private Image last;
  private Button button;
  private Hint hint;
  private boolean busy;
  private int w, h;

  @Override public IBinder onBind(Intent i) { return null; }

  @Override public int onStartCommand(Intent i, int flags, int id) {
    if (i == null || projection != null) return START_NOT_STICKY;
    getSystemService(NotificationManager.class).createNotificationChannel(
        new NotificationChannel("c", "Помощник", NotificationManager.IMPORTANCE_LOW));
    startForeground(1, new Notification.Builder(this, "c").setContentTitle("Помощник башни включён")
        .setSmallIcon(android.R.drawable.ic_menu_compass).build());
    wm = getSystemService(WindowManager.class);
    DisplayMetrics m = new DisplayMetrics();
    wm.getDefaultDisplay().getRealMetrics(m);
    w = m.widthPixels; h = m.heightPixels;
    projection = getSystemService(MediaProjectionManager.class)
        .getMediaProjection(i.getIntExtra("res", 0), (Intent) i.getParcelableExtra("data"));
    projection.registerCallback(new MediaProjection.Callback() {
      @Override public void onStop() { stopSelf(); }
    }, ui);
    reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3);
    reader.setOnImageAvailableListener(r -> {
      Image img = r.acquireLatestImage();
      if (img == null) return;
      if (last != null) last.close();
      last = img;
    }, ui);
    display = projection.createVirtualDisplay("h", w, h, m.densityDpi, 16, reader.getSurface(), null, ui);

    hint = new Hint(this);
    WindowManager.LayoutParams full = params(-1, -1, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
    full.alpha = 0.8f;
    wm.addView(hint, full);

    button = new Button(this);
    button.setText("?");
    WindowManager.LayoutParams p = params(170, 170, 0);
    p.gravity = Gravity.TOP | Gravity.RIGHT;
    p.y = h / 5;
    button.setOnClickListener(v -> press());
    button.setOnLongClickListener(v -> { stopSelf(); return true; });
    wm.addView(button, p);
    return START_NOT_STICKY;
  }

  private WindowManager.LayoutParams params(int pw, int ph, int extra) {
    WindowManager.LayoutParams p = new WindowManager.LayoutParams(pw, ph,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | extra,
        PixelFormat.TRANSLUCENT);
    p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
    return p;
  }

  private void press() {
    if (busy) return;
    if (hint.result != null) { hint.result = null; hint.invalidate(); button.setText("?"); return; }
    busy = true;
    button.setVisibility(View.INVISIBLE);
    ui.postDelayed(() -> {
      int[] px = grab();
      button.setVisibility(View.VISIBLE);
      button.setText("...");
      new Thread(() -> {
        Solver.Result r = px == null ? null : new Solver().solve(px, w, h);
        ui.post(() -> {
          busy = false;
          hint.result = r; hint.invalidate();
          button.setText(r == null ? "?" : "X");
          if (r == null) Toast.makeText(this, "Не вижу животное или платформу", Toast.LENGTH_SHORT).show();
        });
      }).start();
    }, 350);
  }

  private int[] grab() {
    if (last == null) return null;
    Image.Plane p = last.getPlanes()[0];
    java.nio.ByteBuffer b = p.getBuffer();
    int[] px = new int[w * h];
    for (int y = 0; y < h; y++)
      for (int x = 0; x < w; x++) {
        int o = y * p.getRowStride() + x * p.getPixelStride();
        px[y * w + x] = (b.get(o) & 255) << 16 | (b.get(o + 1) & 255) << 8 | (b.get(o + 2) & 255);
      }
    return px;
  }

  @Override public void onDestroy() {
    if (button != null) wm.removeView(button);
    if (hint != null) wm.removeView(hint);
    if (display != null) display.release();
    if (projection != null) projection.stop();
    super.onDestroy();
  }

  static class Hint extends View {
    Solver.Result result;
    private final Paint paint = new Paint();
    Hint(Context c) { super(c); }
    @Override protected void onDraw(Canvas c) {
      if (result == null) return;
      int[] at = new int[2];
      getLocationOnScreen(at);
      c.translate(-at[0], -at[1]);
      paint.setStrokeWidth(9);
      paint.setColor(result.safe ? Color.rgb(0, 120, 0) : Color.RED);
      c.drawPoint(result.start, result.bestY, paint);
      paint.setColor(Color.WHITE);
      c.drawPoint(result.land, result.bestY, paint);
      paint.setTextSize(60);
      paint.setColor(Color.BLACK);
      c.drawText("Тапов: " + result.taps + (result.safe ? "" : " (рискованно)"), 80, 420, paint);
    }
  }
}
