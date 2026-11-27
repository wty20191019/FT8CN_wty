package com.bg7yoz.ft8cn.grid_tracker;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.util.Log;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import com.bg7yoz.ft8cn.Ft8Message;
import com.bg7yoz.ft8cn.GeneralVariables;
import com.bg7yoz.ft8cn.R;
import com.bg7yoz.ft8cn.database.DatabaseOpr;
import com.bg7yoz.ft8cn.log.QSLRecordStr;
import com.bg7yoz.ft8cn.maidenhead.MaidenheadGrid;
import com.google.android.gms.maps.model.LatLng;

import org.osmdroid.tileprovider.modules.DatabaseFileArchive;
import org.osmdroid.util.MapTileIndex;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 以“我的网格”为中心的方位等距投影（Azimuthal Equidistant）世界地图。
 * 方位等距投影中，从中心出发的方位角就是真实方位角，半径与真实距离成正比，
 * 适合用来观察通联路径和调整定向天线。
 *
 * @author wty
 */
public class AeqdMapView extends View {
    private static final String TAG = "AeqdMapView";

    private static final int BASE_SIZE = 2048;                 //底图分辨率
    private static final float BASE_RADIUS = BASE_SIZE / 2f;   //底图半径（像素）
    private static final double S = BASE_RADIUS / Math.PI;     //角距（弧度）到像素的换算
    private static final double EARTH_RADIUS_KM = 6371.0088;
    private static final double MAX_MERCATOR_LAT = 85.05112878;
    private static final int WORLD_ZOOM = 3;                   //离线地图z3刚好是2048像素世界图
    private static final int OCEAN_COLOR = 0xFF090D28;

    private static final int RING_STEP_KM = 3000;
    private static final int MAX_RING_KM = 18000;

    private final Context context;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final Paint basePaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint bgPaint = new Paint();
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint centerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerQsoPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lineMinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lineOtherPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lineHistoryPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridStrokeQsxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridStrokeQsoPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridStrokeQslPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridFillQsxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridFillQsoPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridFillQslPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hudTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint popupBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint popupTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint loadingTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Matrix baseMatrix = new Matrix();
    private final RectF popupRect = new RectF();
    private final float[] projected = new float[2];

    private final Path liveMinePath = new Path();
    private final Path liveOtherPath = new Path();
    private final Path gridQsxPath = new Path();
    private final Path gridQsoPath = new Path();
    private final Path gridQslPath = new Path();
    private float[] historySegments = new float[1024];

    private final ArrayList<GeoLine> liveLines = new ArrayList<>();
    private final ArrayList<GeoLine> historyLines = new ArrayList<>();
    private final ArrayList<GridOsmMapView.GridStateSnapshot> gridStates = new ArrayList<>();
    private final ArrayList<CqMarker> markers = new ArrayList<>();

    private String centerGrid = "";
    private String centerCall = "";
    private double centerLat, centerLon;
    private double sinLat0, cosLat0;
    private boolean centerReady = false;

    private Bitmap baseBitmap;
    private volatile boolean baseLoading = false;
    private int baseGeneration = 0;

    private float zoom = 1f;
    private float minZoom = 0.2f;
    private float maxZoom = 8f;
    private float fitZoom = 1f;
    private float panX = 0f;
    private float panY = 0f;
    private boolean viewInitialized = false;

    private CqMarker selectedMarker = null;
    private long lastDebugLogTime = 0;

    private final GestureDetector gestureDetector;
    private ScaleGestureDetector scaleDetector;

    public AeqdMapView(Context context) {
        this(context, null);
    }

    public AeqdMapView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public AeqdMapView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        this.context = context;
        initPaints();
        gestureDetector = new GestureDetector(context, new GestureListener());
        scaleDetector = new ScaleGestureDetector(context, new ScaleListener());
        setClickable(true);
        setFocusable(true);
    }

    private void initPaints() {
        bgPaint.setColor(0xFF05070F);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(dp(1f));
        ringPaint.setColor(0x40FFFFFF);
        ringTextPaint.setColor(0xB0FFFFFF);
        ringTextPaint.setTextSize(sp(9f));
        ringTextPaint.setTextAlign(Paint.Align.CENTER);
        tickPaint.setStyle(Paint.Style.STROKE);
        tickPaint.setStrokeWidth(dp(1f));
        tickPaint.setColor(0x28FFFFFF);
        centerPaint.setStyle(Paint.Style.FILL);
        centerPaint.setColor(0xFF36DFCB);
        markerPaint.setStyle(Paint.Style.FILL);
        markerPaint.setColor(0xFFFF5252);
        markerQsoPaint.setStyle(Paint.Style.FILL);
        markerQsoPaint.setColor(0xFF69F0AE);
        markerTextPaint.setColor(0xFFFFFFFF);
        markerTextPaint.setTextSize(sp(9f));
        markerTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
        markerTextPaint.setShadowLayer(dp(2f), 0, 0, 0xFF000000);
        lineMinePaint.setStyle(Paint.Style.STROKE);
        lineMinePaint.setStrokeWidth(dp(2.2f));
        lineMinePaint.setColor(0xE0FF1E27);
        lineOtherPaint.setStyle(Paint.Style.STROKE);
        lineOtherPaint.setStrokeWidth(dp(1.8f));
        lineOtherPaint.setColor(0xD0FFFFFF);
        lineHistoryPaint.setStyle(Paint.Style.STROKE);
        lineHistoryPaint.setStrokeWidth(dp(1.2f));
        lineHistoryPaint.setColor(0x802196F3);

        gridStrokeQsxPaint.setStyle(Paint.Style.STROKE);
        gridStrokeQsxPaint.setStrokeWidth(dp(1.5f));
        gridStrokeQsxPaint.setColor(context.getColor(R.color.tracker_grid_border_qsx_color));
        gridStrokeQsoPaint.setStyle(Paint.Style.STROKE);
        gridStrokeQsoPaint.setStrokeWidth(dp(1.5f));
        gridStrokeQsoPaint.setColor(context.getColor(R.color.tracker_grid_border_qso_color));
        gridStrokeQslPaint.setStyle(Paint.Style.STROKE);
        gridStrokeQslPaint.setStrokeWidth(dp(1.5f));
        gridStrokeQslPaint.setColor(context.getColor(R.color.tracker_grid_border_qsl_color));
        gridFillQsxPaint.setStyle(Paint.Style.FILL);
        gridFillQsxPaint.setColor(context.getColor(R.color.tracker_sample_qsx_color));
        gridFillQsoPaint.setStyle(Paint.Style.FILL);
        gridFillQsoPaint.setColor(context.getColor(R.color.tracker_sample_qso_color));
        gridFillQslPaint.setStyle(Paint.Style.FILL);
        gridFillQslPaint.setColor(context.getColor(R.color.tracker_sample_qsl_color));

        hudTextPaint.setColor(0xB0FFFFFF);
        hudTextPaint.setTextSize(sp(10f));
        hudTextPaint.setShadowLayer(dp(2f), 0, 0, 0xFF000000);

        popupBgPaint.setColor(0xE6000000);
        popupBgPaint.setStyle(Paint.Style.FILL);
        popupTextPaint.setColor(0xFFFFFFFF);
        popupTextPaint.setTextSize(sp(11f));
        popupTextPaint.setAntiAlias(true);

        loadingTextPaint.setColor(0xFFFFFFFF);
        loadingTextPaint.setTextSize(sp(13f));
        loadingTextPaint.setTextAlign(Paint.Align.CENTER);
        loadingTextPaint.setShadowLayer(dp(3f), 0, 0, 0xFF000000);
    }

    private float dp(float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value
                , getResources().getDisplayMetrics());
    }

    private float sp(float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value
                , getResources().getDisplayMetrics());
    }

    // ======================== 对外数据接口 ========================

    /**
     * 设置投影中心（我的网格）。返回false表示网格无效。
     */
    public boolean setCenterGrid(String grid) {
        LatLng center = MaidenheadGrid.gridToLatLng(grid);
        if (center == null) return false;
        String key = grid.toUpperCase(Locale.US);
        if (centerReady && key.equals(centerGrid)) return true;

        centerGrid = key;
        centerCall = GeneralVariables.myCallsign == null ? "" : GeneralVariables.myCallsign;
        centerLat = Math.toRadians(center.latitude);
        centerLon = Math.toRadians(center.longitude);
        sinLat0 = Math.sin(centerLat);
        cosLat0 = Math.cos(centerLat);
        centerReady = true;
        selectedMarker = null;
        viewInitialized = false;
        zoom = fitZoom;
        panX = 0;
        panY = 0;

        rebuildAllGeometry();
        loadBaseBitmap();
        invalidate();
        return true;
    }

    /**
     * 更新本时隙的实时消息（QSO连线、CQ标记）。
     */
    public void updateLive(List<Ft8Message> messages, DatabaseOpr db) {
        final ArrayList<Ft8Message> copy = messages == null ? null : new ArrayList<>(messages);
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    updateLive(copy, db);
                }
            });
            return;
        }
        liveLines.clear();
        markers.clear();
        if (messages != null) {
            for (Ft8Message msg : messages) {
                if (msg == null) continue;
                String fromGrid = msg.getMaidenheadGrid(db);
                LatLng from = MaidenheadGrid.gridToLatLng(fromGrid);
                if (from == null) from = msg.fromLatLng;
                LatLng to = MaidenheadGrid.gridToLatLng(msg.getToMaidenheadGrid(db));
                if (to == null) to = msg.toLatLng;

                if (from != null && to != null
                        && !(Math.abs(from.latitude - to.latitude) < 1e-6
                        && Math.abs(from.longitude - to.longitude) < 1e-6)) {
                    liveLines.add(new GeoLine(from.latitude, from.longitude
                            , to.latitude, to.longitude, msg.inMyCall()));
                }

                if (msg.checkIsCQ()) {
                    LatLng cq = MaidenheadGrid.gridToLatLng(fromGrid);
                    if (cq == null) continue;
                    CqMarker marker = new CqMarker();
                    marker.lat = cq.latitude;
                    marker.lon = cq.longitude;
                    marker.call = msg.getCallsignFrom() == null ? "" : msg.getCallsignFrom();
                    marker.grid = fromGrid == null ? "" : fromGrid;
                    marker.text = msg.getMessageText();
                    marker.snr = msg.snr;
                    marker.dt = msg.time_sec;
                    marker.isQso = GeneralVariables.checkQSLCallsign(marker.call);
                    prepareMarker(marker);
                    markers.add(marker);
                }
            }
        }
        rebuildLivePaths();
        invalidate();
    }

    public void clearLive() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    clearLive();
                }
            });
            return;
        }
        liveLines.clear();
        markers.clear();
        selectedMarker = null;
        rebuildLivePaths();
        invalidate();
    }

    /**
     * 更新网格色块快照。
     */
    public void setGridStates(List<GridOsmMapView.GridStateSnapshot> states) {
        final ArrayList<GridOsmMapView.GridStateSnapshot> copy = new ArrayList<>();
        if (states != null) copy.addAll(states);
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    setGridStates(copy);
                }
            });
            return;
        }
        gridStates.clear();
        gridStates.addAll(copy);
        rebuildGridPaths();
        Log.i(TAG, "grid states=" + gridStates.size());
        invalidate();
    }

    /**
     * 更新历史 QSL 连线。
     */
    public void setHistoryRecords(List<QSLRecordStr> records) {
        final ArrayList<QSLRecordStr> copy = records == null ? null : new ArrayList<>(records);
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    setHistoryRecords(copy);
                }
            });
            return;
        }
        historyLines.clear();
        if (records != null) {
            for (QSLRecordStr record : records) {
                if (record == null) continue;
                LatLng from = MaidenheadGrid.gridToLatLng(record.getGridsquare());
                LatLng to = MaidenheadGrid.gridToLatLng(record.getMy_gridsquare());
                if (from == null || to == null) continue;
                historyLines.add(new GeoLine(from.latitude, from.longitude
                        , to.latitude, to.longitude, false));
            }
        }
        rebuildHistorySegments();
        Log.i(TAG, "history lines=" + historyLines.size()
                + " segments=" + (historySegments.length / 4));
        invalidate();
    }

    // ======================== 几何重建 ========================

    private void rebuildAllGeometry() {
        if (!centerReady) return;
        rebuildLivePaths();
        rebuildGridPaths();
        rebuildHistorySegments();
        for (CqMarker marker : markers) prepareMarker(marker);
    }

    private void rebuildLivePaths() {
        liveMinePath.reset();
        liveOtherPath.reset();
        if (!centerReady) return;
        for (GeoLine line : liveLines) {
            Path path = line.mine ? liveMinePath : liveOtherPath;
            appendGreatCircle(path, line.lat1, line.lon1, line.lat2, line.lon2, false);
        }
        for (CqMarker marker : markers) prepareMarker(marker);
    }

    private void rebuildGridPaths() {
        gridQsxPath.reset();
        gridQsoPath.reset();
        gridQslPath.reset();
        if (!centerReady) return;
        for (GridOsmMapView.GridStateSnapshot state : gridStates) {
            if (state == null || state.grid == null || state.grid.isEmpty()) continue;
            Path path = gridQsxPath;
            if (state.mode == GridOsmMapView.GridMode.QSO) path = gridQsoPath;
            else if (state.mode == GridOsmMapView.GridMode.QSL) path = gridQslPath;

            LatLng[] polygon = MaidenheadGrid.gridToPolygon(state.grid);
            if (polygon == null || polygon.length < 3) continue;
            boolean firstEdge = true;
            for (int i = 0; i < polygon.length; i++) {
                LatLng a = polygon[i];
                LatLng b = polygon[(i + 1) % polygon.length];
                appendGreatCircle(path, a.latitude, a.longitude
                        , b.latitude, b.longitude, !firstEdge, 6);
                firstEdge = false;
            }
            path.close();
        }
    }

    private void rebuildHistorySegments() {
        FloatList list = new FloatList();
        if (centerReady) {
            for (GeoLine line : historyLines) {
                appendSegments(list, line.lat1, line.lon1, line.lat2, line.lon2, 24);
            }
        }
        historySegments = list.toArray();
    }

    /**
     * 把一条大圆航线投影后加入Path。
     */
    private boolean appendGreatCircle(Path path, double lat1d, double lon1d
            , double lat2d, double lon2d, boolean skipFirst) {
        return appendGreatCircle(path, lat1d, lon1d, lat2d, lon2d, skipFirst, -1);
    }

    /**
     * 把一条大圆航线投影后加入Path。
     *
     * @param fixedSegments 大于0时使用固定分段数，否则按距离自适应
     * @return 是否加入成功
     */
    private boolean appendGreatCircle(Path path, double lat1d, double lon1d
            , double lat2d, double lon2d, boolean skipFirst, int fixedSegments) {
        if (!centerReady) return false;
        double phi1 = Math.toRadians(lat1d);
        double phi2 = Math.toRadians(lat2d);
        double lam1 = Math.toRadians(lon1d);
        double lam2 = Math.toRadians(lon2d);
        double dLon = normalizeRad(lam2 - lam1);
        double cosD = clamp(Math.sin(phi1) * Math.sin(phi2)
                + Math.cos(phi1) * Math.cos(phi2) * Math.cos(dLon), -1, 1);
        double d = Math.acos(cosD);

        int segments = fixedSegments > 0 ? fixedSegments
                : (int) Math.max(12, Math.min(96, Math.toDegrees(d) * Math.PI / 180
                * EARTH_RADIUS_KM / 250));
        if (d < 1e-9) segments = 1;
        double sinD = Math.sin(d);
        double cosPhi1 = Math.cos(phi1);
        double cosPhi2 = Math.cos(phi2);
        double sinPhi1 = Math.sin(phi1);
        double sinPhi2 = Math.sin(phi2);

        for (int i = 0; i <= segments; i++) {
            if (skipFirst && i == 0) continue;
            double f = segments == 0 ? 0 : (double) i / segments;
            double lat, lon;
            if (d < 1e-9) {
                lat = phi1;
                lon = lam1;
            } else {
                double a = Math.sin((1 - f) * d) / sinD;
                double b = Math.sin(f * d) / sinD;
                double x = a * cosPhi1 * Math.cos(lam1) + b * cosPhi2 * Math.cos(lam2);
                double y = a * cosPhi1 * Math.sin(lam1) + b * cosPhi2 * Math.sin(lam2);
                double z = a * sinPhi1 + b * sinPhi2;
                lat = Math.atan2(z, Math.sqrt(x * x + y * y));
                lon = Math.atan2(y, x);
            }
            projectToBase(lat, lon, projected);
            if (i == 0 && !skipFirst) {
                path.moveTo(projected[0], projected[1]);
            } else {
                path.lineTo(projected[0], projected[1]);
            }
        }
        return true;
    }

    /**
     * 把一条大圆航线投影成线段，写入float数组（x1,y1,x2,y2）。
     */
    private void appendSegments(FloatList out, double lat1d, double lon1d
            , double lat2d, double lon2d, int maxSegments) {
        if (!centerReady) return;
        double phi1 = Math.toRadians(lat1d);
        double phi2 = Math.toRadians(lat2d);
        double lam1 = Math.toRadians(lon1d);
        double lam2 = Math.toRadians(lon2d);
        double dLon = normalizeRad(lam2 - lam1);
        double cosD = clamp(Math.sin(phi1) * Math.sin(phi2)
                + Math.cos(phi1) * Math.cos(phi2) * Math.cos(dLon), -1, 1);
        double d = Math.acos(cosD);
        int segments = Math.max(6, Math.min(maxSegments
                , (int) (d * EARTH_RADIUS_KM / 700)));
        double sinD = Math.sin(d);
        double cosPhi1 = Math.cos(phi1);
        double cosPhi2 = Math.cos(phi2);
        double sinPhi1 = Math.sin(phi1);
        double sinPhi2 = Math.sin(phi2);
        float prevX = 0, prevY = 0;
        for (int i = 0; i <= segments; i++) {
            double f = (double) i / segments;
            double lat, lon;
            if (d < 1e-9) {
                lat = phi1;
                lon = lam1;
            } else {
                double a = Math.sin((1 - f) * d) / sinD;
                double b = Math.sin(f * d) / sinD;
                double x = a * cosPhi1 * Math.cos(lam1) + b * cosPhi2 * Math.cos(lam2);
                double y = a * cosPhi1 * Math.sin(lam1) + b * cosPhi2 * Math.sin(lam2);
                double z = a * sinPhi1 + b * sinPhi2;
                lat = Math.atan2(z, Math.sqrt(x * x + y * y));
                lon = Math.atan2(y, x);
            }
            projectToBase(lat, lon, projected);
            if (i > 0) out.add(prevX, prevY, projected[0], projected[1]);
            prevX = projected[0];
            prevY = projected[1];
        }
    }

    /**
     * 经纬度 -> AEQD底图坐标（原点在中心，北向上，y向下）。
     */
    private void projectToBase(double lat, double lon, float[] out) {
        double dLon = normalizeRad(lon - centerLon);
        double cosLat = Math.cos(lat);
        double ux = cosLat * Math.sin(dLon);
        double uy = cosLat0 * Math.sin(lat) - sinLat0 * cosLat * Math.cos(dLon);
        double norm = Math.sqrt(ux * ux + uy * uy);
        double cosC = clamp(sinLat0 * Math.sin(lat) + cosLat0 * cosLat * Math.cos(dLon)
                , -1, 1);
        double c = Math.atan2(norm, cosC);
        double bx, by;
        if (norm < 1e-12) {
            if (cosC > 0) {
                bx = 0;
                by = 0;
            } else {
                bx = c;
                by = 0;
            }
        } else {
            bx = c * ux / norm;
            by = c * uy / norm;
        }
        out[0] = (float) (S * bx);
        out[1] = (float) (-S * by);
    }

    private void prepareMarker(CqMarker marker) {
        if (!centerReady) return;
        double lat = Math.toRadians(marker.lat);
        double lon = Math.toRadians(marker.lon);
        double dLon = normalizeRad(lon - centerLon);
        double cosC = clamp(sinLat0 * Math.sin(lat)
                + cosLat0 * Math.cos(lat) * Math.cos(dLon), -1, 1);
        marker.distanceKm = Math.acos(cosC) * EARTH_RADIUS_KM;
        double y = Math.sin(dLon) * Math.cos(lat);
        double x = cosLat0 * Math.sin(lat)
                - sinLat0 * Math.cos(lat) * Math.cos(dLon);
        marker.bearing = (Math.toDegrees(Math.atan2(y, x)) + 360) % 360;
    }

    // ======================== 底图生成 ========================

    private void loadBaseBitmap() {
        if (!centerReady) return;
        final String gridKey = centerGrid;
        final double lat0 = centerLat;
        final double lon0 = centerLon;
        final int generation = ++baseGeneration;
        baseLoading = true;
        baseBitmap = null;
        invalidate();

        new Thread(new Runnable() {
            @Override
            public void run() {
                Bitmap bitmap = null;
                File cacheFile = new File(context.getCacheDir()
                        , "aeqd_" + gridKey + "_" + BASE_SIZE + ".png");
                if (cacheFile.exists()) {
                    try {
                        BitmapFactory.Options options = new BitmapFactory.Options();
                        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
                        bitmap = BitmapFactory.decodeFile(cacheFile.getAbsolutePath(), options);
                    } catch (Throwable e) {
                        Log.w(TAG, "读取AEQD缓存失败: " + e.getMessage());
                    }
                }
                if (bitmap == null) {
                    bitmap = renderBaseBitmap(lat0, lon0);
                    if (bitmap != null) {
                        try {
                            FileOutputStream out = new FileOutputStream(cacheFile);
                            try {
                                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
                            } finally {
                                out.close();
                            }
                        } catch (Throwable e) {
                            Log.w(TAG, "保存AEQD底图失败: " + e.getMessage());
                        }
                    }
                }
                final Bitmap result = bitmap;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (generation != baseGeneration) return;
                        baseBitmap = result;
                        baseLoading = false;
                        invalidate();
                    }
                });
            }
        }, "aeqd-base").start();
    }

    /**
     * 从离线世界瓦片中采样，生成方位等距底图。
     */
    private Bitmap renderBaseBitmap(double lat0, double lon0) {
        try {
            int size = BASE_SIZE;
            int[] mosaic = new int[size * size];
            Arrays.fill(mosaic, OCEAN_COLOR);
            buildMercatorMosaic(mosaic, size);

            int[] chunkPixels = new int[256 * 256];
            Bitmap output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            double sinLat0 = Math.sin(lat0);
            double cosLat0 = Math.cos(lat0);
            double cx = size / 2.0;
            double cy = size / 2.0;
            int chunk = 256;

            for (int y0 = 0; y0 < size; y0 += chunk) {
                for (int x0 = 0; x0 < size; x0 += chunk) {
                    for (int yy = 0; yy < chunk; yy++) {
                        int y = y0 + yy;
                        double dy = (cy - y) / S;
                        for (int xx = 0; xx < chunk; xx++) {
                            int x = x0 + xx;
                            double dx = (x - cx) / S;
                            double r = Math.sqrt(dx * dx + dy * dy);
                            int color = 0;
                            if (r <= Math.PI) {
                                double lat, lon;
                                if (r < 1e-9) {
                                    lat = lat0;
                                    lon = lon0;
                                } else {
                                    double sinC = Math.sin(r);
                                    double cosC = Math.cos(r);
                                    double sinLat = cosC * sinLat0
                                            + dy * sinC * cosLat0 / r;
                                    lat = Math.asin(clamp(sinLat, -1, 1));
                                    lon = lon0 + Math.atan2(dx * sinC
                                            , r * cosLat0 * cosC - dy * sinLat0);
                                }
                                lon = normalizeRad(lon);
                                double latDeg = Math.toDegrees(lat);
                                if (latDeg > MAX_MERCATOR_LAT) latDeg = MAX_MERCATOR_LAT;
                                if (latDeg < -MAX_MERCATOR_LAT) latDeg = -MAX_MERCATOR_LAT;
                                double mercN = Math.log(Math.tan(Math.PI / 4
                                        + Math.toRadians(latDeg) / 2));
                                int my = (int) ((1 - mercN / Math.PI) / 2 * size);
                                if (my < 0) my = 0;
                                if (my >= size) my = size - 1;
                                int mx = (int) (((lon + Math.PI) / (2 * Math.PI)) * size);
                                mx = ((mx % size) + size) % size;
                                color = mosaic[my * size + mx];
                            }
                            chunkPixels[yy * chunk + xx] = color;
                        }
                    }
                    output.setPixels(chunkPixels, 0, chunk, x0, y0, chunk, chunk);
                }
            }
            return output;
        } catch (Throwable e) {
            Log.e(TAG, "生成AEQD底图失败: " + e.getMessage(), e);
            return null;
        }
    }

    /**
     * 用离线 world_z5.sqlite 的 z3 瓦片拼出 2048x2048 的Mercator世界图。
     */
    private void buildMercatorMosaic(int[] mosaic, int size) {
        DatabaseFileArchive archive = null;
        try {
            String dbPath = GridOsmMapView.getAssetsCacheFile(context
                    , context.getString(R.string.map_name));
            File dbFile = new File(dbPath);
            if (!dbFile.exists()) return;

            archive = DatabaseFileArchive.getDatabaseFileArchive(dbFile);
            archive.setIgnoreTileSource(true);

            int tiles = 1 << WORLD_ZOOM;
            int tileSize = size / tiles;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap tile = null;
            Bitmap scaled = null;
            int[] tilePixels = new int[tileSize * tileSize];

            for (int ty = 0; ty < tiles; ty++) {
                for (int tx = 0; tx < tiles; tx++) {
                    byte[] bytes = archive.getImage(null
                            , MapTileIndex.getTileIndex(WORLD_ZOOM, tx, ty));
                    if (bytes == null) continue;
                    tile = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
                    if (tile == null) continue;
                    if (tile.getWidth() != tileSize || tile.getHeight() != tileSize) {
                        scaled = Bitmap.createScaledBitmap(tile, tileSize, tileSize, true);
                        scaled.getPixels(tilePixels, 0, tileSize, 0, 0, tileSize, tileSize);
                        scaled.recycle();
                        scaled = null;
                        tile.recycle();
                    } else {
                        tile.getPixels(tilePixels, 0, tileSize, 0, 0, tileSize, tileSize);
                        tile.recycle();
                    }
                    tile = null;
                    int destX = tx * tileSize;
                    for (int row = 0; row < tileSize; row++) {
                        System.arraycopy(tilePixels, row * tileSize, mosaic
                                , (ty * tileSize + row) * size + destX, tileSize);
                    }
                }
            }
        } catch (Throwable e) {
            Log.e(TAG, "拼接离线地图失败: " + e.getMessage(), e);
        } finally {
            if (archive != null) {
                try {
                    archive.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    // ======================== 绘制 ========================

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        fitZoom = Math.min(w, h) * 0.96f / (2 * BASE_RADIUS);
        minZoom = fitZoom * 0.55f;
        maxZoom = fitZoom * 8f;
        if (!viewInitialized) {
            zoom = fitZoom;
            panX = 0;
            panY = 0;
            viewInitialized = true;
        } else {
            zoom = clamp(zoom, minZoom, maxZoom);
            clampPan();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(bgPaint.getColor());
        if (!centerReady) {
            return;
        }

        float centerX = getWidth() / 2f + panX;
        float centerY = getHeight() / 2f + panY;

        if (System.currentTimeMillis() - lastDebugLogTime > 3000) {
            lastDebugLogTime = System.currentTimeMillis();
            Log.i(TAG, "onDraw w=" + getWidth() + " h=" + getHeight()
                    + " zoom=" + zoom + " fit=" + fitZoom
                    + " bmp=" + (baseBitmap == null ? 0 : baseBitmap.getWidth()));
        }

        drawBaseBitmap(canvas);
        drawRings(canvas, centerX, centerY);
        drawGrids(canvas, centerX, centerY);
        drawHistory(canvas, centerX, centerY);
        drawLiveLines(canvas, centerX, centerY);
        drawMarkers(canvas, centerX, centerY);
        drawCenter(canvas, centerX, centerY);
        drawHud(canvas);

        if (baseLoading) {
            canvas.drawText(context.getString(R.string.tracker_aeqd_rendering)
                    , getWidth() / 2f, getHeight() / 2f, loadingTextPaint);
        }

        if (selectedMarker != null) {
            drawPopup(canvas, selectedMarker, centerX, centerY);
        }
    }

    private void drawBaseBitmap(Canvas canvas) {
        if (baseBitmap == null) return;
        baseMatrix.reset();
        baseMatrix.setScale(zoom, zoom);
        baseMatrix.postTranslate(getWidth() / 2f + panX - BASE_RADIUS * zoom
                , getHeight() / 2f + panY - BASE_RADIUS * zoom);
        canvas.drawBitmap(baseBitmap, baseMatrix, basePaint);
    }

    private void drawRings(Canvas canvas, float centerX, float centerY) {
        float rimRadius = (float) (zoom * S * Math.PI);
        for (int km = RING_STEP_KM; km <= MAX_RING_KM; km += RING_STEP_KM) {
            float radius = (float) (zoom * S * km / EARTH_RADIUS_KM);
            if (radius > rimRadius + 1) break;
            canvas.drawCircle(centerX, centerY, radius, ringPaint);
            double angle = Math.toRadians(-45);
            float tx = centerX + (float) (Math.cos(angle) * radius);
            float ty = centerY + (float) (Math.sin(angle) * radius);
            canvas.drawText(km + " km", tx, ty, ringTextPaint);
        }

        //方位刻度（0°在正上方）
        float tickOuter = rimRadius;
        float tickInner = rimRadius - dp(6f);
        float labelRadius = rimRadius + dp(12f);
        for (int deg = 0; deg < 360; deg += 30) {
            double rad = Math.toRadians(deg);
            float dx = (float) Math.sin(rad);
            float dy = (float) -Math.cos(rad);
            canvas.drawLine(centerX + dx * tickInner, centerY + dy * tickInner
                    , centerX + dx * tickOuter, centerY + dy * tickOuter, tickPaint);
            String label;
            if (deg == 0) label = "N";
            else if (deg == 90) label = "E";
            else if (deg == 180) label = "S";
            else if (deg == 270) label = "W";
            else label = String.valueOf(deg);
            canvas.drawText(label, centerX + dx * labelRadius
                    , centerY + dy * labelRadius + dp(3f), ringTextPaint);
        }
    }

    private void drawGrids(Canvas canvas, float centerX, float centerY) {
        canvas.save();
        canvas.translate(centerX, centerY);
        canvas.scale(zoom, zoom);
        canvas.drawPath(gridQsxPath, gridFillQsxPaint);
        canvas.drawPath(gridQsoPath, gridFillQsoPaint);
        canvas.drawPath(gridQslPath, gridFillQslPaint);
        float strokeWidth = dp(1.5f) / zoom;
        gridStrokeQsxPaint.setStrokeWidth(strokeWidth);
        gridStrokeQsoPaint.setStrokeWidth(strokeWidth);
        gridStrokeQslPaint.setStrokeWidth(strokeWidth);
        canvas.drawPath(gridQsxPath, gridStrokeQsxPaint);
        canvas.drawPath(gridQsoPath, gridStrokeQsoPaint);
        canvas.drawPath(gridQslPath, gridStrokeQslPaint);
        canvas.restore();
    }

    private void drawHistory(Canvas canvas, float centerX, float centerY) {
        if (historySegments.length == 0) return;
        canvas.save();
        canvas.translate(centerX, centerY);
        canvas.scale(zoom, zoom);
        lineHistoryPaint.setStrokeWidth(dp(1.2f) / zoom);
        canvas.drawLines(historySegments, lineHistoryPaint);
        canvas.restore();
    }

    private void drawLiveLines(Canvas canvas, float centerX, float centerY) {
        canvas.save();
        canvas.translate(centerX, centerY);
        canvas.scale(zoom, zoom);
        lineMinePaint.setStrokeWidth(dp(2.2f) / zoom);
        lineOtherPaint.setStrokeWidth(dp(1.8f) / zoom);
        canvas.drawPath(liveOtherPath, lineOtherPaint);
        canvas.drawPath(liveMinePath, lineMinePaint);
        canvas.restore();
    }

    private void drawMarkers(Canvas canvas, float centerX, float centerY) {
        boolean showLabels = zoom >= fitZoom * 1.15f;
        for (CqMarker marker : markers) {
            projectToBase(Math.toRadians(marker.lat), Math.toRadians(marker.lon), projected);
            float sx = centerX + projected[0] * zoom;
            float sy = centerY + projected[1] * zoom;
            if (sx < -dp(40f) || sx > getWidth() + dp(40f)
                    || sy < -dp(40f) || sy > getHeight() + dp(40f)) continue;
            float radius = marker == selectedMarker ? dp(6f) : dp(4f);
            canvas.drawCircle(sx, sy, radius
                    , marker.isQso ? markerQsoPaint : markerPaint);
            canvas.drawCircle(sx, sy, radius, ringPaint);
            if (showLabels || marker == selectedMarker) {
                markerTextPaint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(marker.call, sx, sy - radius - dp(4f), markerTextPaint);
            }
        }
    }

    private void drawCenter(Canvas canvas, float centerX, float centerY) {
        canvas.drawCircle(centerX, centerY, dp(5f), centerPaint);
        canvas.drawCircle(centerX, centerY, dp(9f), ringPaint);
        markerTextPaint.setTextAlign(Paint.Align.CENTER);
        String label = (centerCall.isEmpty() ? "" : centerCall + " ") + centerGrid;
        canvas.drawText(label, centerX, centerY + dp(22f), markerTextPaint);
    }

    private void drawHud(Canvas canvas) {
        String text = String.format(Locale.US, "AEQD  QTH %s  x%.1f"
                , centerGrid, zoom / fitZoom);
        canvas.drawText(text, dp(10f), getHeight() - dp(10f), hudTextPaint);
    }

    private void drawPopup(Canvas canvas, CqMarker marker, float centerX, float centerY) {
        projectToBase(Math.toRadians(marker.lat), Math.toRadians(marker.lon), projected);
        float sx = centerX + projected[0] * zoom;
        float sy = centerY + projected[1] * zoom;

        ArrayList<String> lines = new ArrayList<>();
        lines.add(marker.call + "   " + marker.grid);
        if (marker.text != null && !marker.text.isEmpty()) {
            lines.add(marker.text.length() > 42
                    ? marker.text.substring(0, 42) + "…" : marker.text);
        }
        lines.add(String.format(Locale.US, "SNR %d dBm   dt %.1f s", marker.snr, marker.dt));
        lines.add(String.format(Locale.US, "Az %.0f°   Dist %.0f km"
                , marker.bearing, marker.distanceKm));

        float padding = dp(8f);
        float lineHeight = popupTextPaint.getTextSize() * 1.35f;
        float maxWidth = 0;
        for (String line : lines) {
            maxWidth = Math.max(maxWidth, popupTextPaint.measureText(line));
        }
        float boxWidth = maxWidth + padding * 2;
        float boxHeight = lines.size() * lineHeight + padding * 2;

        float left = sx + dp(12f);
        float top = sy - boxHeight / 2f;
        if (left + boxWidth > getWidth() - dp(4f)) left = sx - boxWidth - dp(12f);
        if (left < dp(4f)) left = dp(4f);
        if (top < dp(4f)) top = dp(4f);
        if (top + boxHeight > getHeight() - dp(4f)) top = getHeight() - boxHeight - dp(4f);

        popupRect.set(left, top, left + boxWidth, top + boxHeight);
        canvas.drawRoundRect(popupRect, dp(6f), dp(6f), popupBgPaint);
        float textX = left + padding;
        float textY = top + padding + popupTextPaint.getTextSize();
        for (String line : lines) {
            canvas.drawText(line, textX, textY, popupTextPaint);
            textY += lineHeight;
        }
    }

    // ======================== 触摸交互 ========================

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        scaleDetector.onTouchEvent(event);
        gestureDetector.onTouchEvent(event);
        if (event.getAction() == MotionEvent.ACTION_UP) {
            performClick();
        }
        return true;
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private class GestureListener extends GestureDetector.SimpleOnGestureListener {
        @Override
        public boolean onDown(MotionEvent e) {
            return true;
        }

        @Override
        public boolean onScroll(MotionEvent e1, MotionEvent e2, float distanceX, float distanceY) {
            if (scaleDetector.isInProgress()) return false;
            panX -= distanceX;
            panY -= distanceY;
            clampPan();
            invalidate();
            return true;
        }

        @Override
        public boolean onSingleTapUp(MotionEvent e) {
            selectMarker(e.getX(), e.getY());
            return true;
        }

        @Override
        public boolean onDoubleTap(MotionEvent e) {
            float oldZoom = zoom;
            zoom = clamp(zoom * 1.6f, minZoom, maxZoom);
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            panX = e.getX() - cx - (zoom / oldZoom) * (e.getX() - cx - panX);
            panY = e.getY() - cy - (zoom / oldZoom) * (e.getY() - cy - panY);
            clampPan();
            invalidate();
            return true;
        }
    }

    private class ScaleListener extends ScaleGestureDetector.SimpleOnScaleGestureListener {
        @Override
        public boolean onScale(ScaleGestureDetector detector) {
            float oldZoom = zoom;
            zoom = clamp(zoom * detector.getScaleFactor(), minZoom, maxZoom);
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            panX = detector.getFocusX() - cx
                    - (zoom / oldZoom) * (detector.getFocusX() - cx - panX);
            panY = detector.getFocusY() - cy
                    - (zoom / oldZoom) * (detector.getFocusY() - cy - panY);
            clampPan();
            invalidate();
            return true;
        }
    }

    private void selectMarker(float touchX, float touchY) {
        float centerX = getWidth() / 2f + panX;
        float centerY = getHeight() / 2f + panY;
        float bestDistance = dp(32f);
        CqMarker best = null;
        for (CqMarker marker : markers) {
            projectToBase(Math.toRadians(marker.lat), Math.toRadians(marker.lon), projected);
            float sx = centerX + projected[0] * zoom;
            float sy = centerY + projected[1] * zoom;
            float distance = (float) Math.hypot(sx - touchX, sy - touchY);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = marker;
            }
        }
        selectedMarker = best;
        invalidate();
    }

    private void clampPan() {
        float limitX = getWidth() / 2f + zoom * BASE_RADIUS * 0.7f;
        float limitY = getHeight() / 2f + zoom * BASE_RADIUS * 0.7f;
        panX = clamp(panX, -limitX, limitX);
        panY = clamp(panY, -limitY, limitY);
    }

    // ======================== 工具 ========================

    private static double normalizeRad(double angle) {
        while (angle > Math.PI) angle -= 2 * Math.PI;
        while (angle < -Math.PI) angle += 2 * Math.PI;
        return angle;
    }

    private static float clamp(float value, float min, float max) {
        return value < min ? min : (value > max ? max : value);
    }

    private static double clamp(double value, double min, double max) {
        return value < min ? min : (value > max ? max : value);
    }

    private static class GeoLine {
        final double lat1, lon1, lat2, lon2;
        final boolean mine;

        GeoLine(double lat1, double lon1, double lat2, double lon2, boolean mine) {
            this.lat1 = lat1;
            this.lon1 = lon1;
            this.lat2 = lat2;
            this.lon2 = lon2;
            this.mine = mine;
        }
    }

    private static class CqMarker {
        double lat, lon;
        String call = "";
        String grid = "";
        String text = "";
        int snr;
        float dt;
        boolean isQso;
        double distanceKm;
        double bearing;
    }

    private static class FloatList {
        private float[] data = new float[1024];
        private int size = 0;

        void add(float x1, float y1, float x2, float y2) {
            if (size + 4 > data.length) {
                data = Arrays.copyOf(data, data.length * 2);
            }
            data[size++] = x1;
            data[size++] = y1;
            data[size++] = x2;
            data[size++] = y2;
        }

        float[] toArray() {
            return size == 0 ? new float[0] : Arrays.copyOf(data, size);
        }
    }
}
