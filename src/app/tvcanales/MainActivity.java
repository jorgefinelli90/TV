package app.tvcanales;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.GestureDetector;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * TV en vivo para celular y para TV box.
 *
 *  Celular:  deslizar a izquierda / derecha = cambiar de canal, lupa = buscar, tocar = ver el nombre.
 *  Control remoto:  arriba / abajo (o CH+ / CH-) = canal, izquierda / derecha = volumen,
 *                   OK = nombre (y OK otra vez = menú).
 *  Menú (☰ arriba a la izquierda): buscar, ventana flotante, transmitir a Chromecast, actualizar lista.
 *
 *  Antes de reproducir cada canal se verifica por HTTP que de verdad transmita (ver StreamProbe);
 *  si no anda, salta solo al siguiente. Los canales vecinos se verifican por adelantado
 *  para que cambiar de canal sea casi instantáneo.
 */
public class MainActivity extends Activity implements SurfaceHolder.Callback {

    // ===================== CONFIGURACIÓN =====================
    /** Lista de canales (formato M3U). Se puede cambiar por cualquier otra lista de iptv-org. */
    private static final String PLAYLIST_URL = "https://iptv-org.github.io/iptv/languages/spa.m3u";

    /** Tiempo máximo para que el reproductor prepare un canal ya verificado. */
    private static final long PREPARE_TIMEOUT_MS = 8000;
    /** Tiempo máximo desde que se prepara hasta que aparece la primera imagen. */
    private static final long RENDER_TIMEOUT_MS = 6000;
    /** Tiempo máximo cortado por falta de buffer (sin que el video avance) antes de reconectar. */
    private static final long BUFFER_TIMEOUT_MS = 12000;
    /** Presupuesto total para verificar un canal por HTTP. */
    private static final int PROBE_BUDGET_MS = 8000;
    /** Cuántos canales seguidos pueden estar caídos antes de frenar y avisar. */
    private static final int MAX_SKIPS = 40;
    /** Canales que se verifican por adelantado en cada dirección. */
    private static final int PREFETCH_AHEAD = 4;
    private static final int PREFETCH_BEHIND = 2;
    /** Si el reproductor falla tantas veces seguidas, deja de marcar canales como caídos (puede ser el equipo). */
    private static final int MAX_PLAYER_FAILS_TO_BLAME_CHANNEL = 8;
    /** Cuántos de los canales "elegidos" (los primeros) se verifican en segundo plano al abrir. */
    private static final int SCAN_FIRST = 60;
    /** Cuánto queda visible el cartel con el nombre del canal. */
    private static final long OSD_MS = 3500;
    /** Tiempo máximo para que el Chromecast empiece a mostrar un canal. */
    private static final long CAST_LOAD_TIMEOUT_MS = 20000;
    /** Canales seguidos que puede rechazar el Chromecast antes de frenar y avisar. */
    private static final int MAX_CAST_FAILS = 3;
    private static final String ACTION_PIP_PREV = "app.tvcanales.PIP_PREV";
    private static final String ACTION_PIP_NEXT = "app.tvcanales.PIP_NEXT";
    // =========================================================

    private final Handler handler = new Handler(Looper.getMainLooper());

    private StreamProbe probe;
    private AudioManager audio;
    private boolean isTv;

    private FrameLayout root;
    private AspectSurface surface;
    private ProgressBar spinner;
    private TextView osd;
    private TextView status;
    private SearchIconView searchIcon;
    private MenuIconView menuIcon;
    private LinearLayout castPanel;
    private TextView castTitle;
    private TextView castSub;
    private LinearLayout searchPanel;
    private EditText searchBox;
    private TextView countryChip;
    private TextView categoryChip;
    /** Filtro de país (código, ej. "ar"; "" = sin país) y de categoría (ej. "News"; "" = sin categoría). null = todos. */
    private String filterCountry;
    private String filterCategory;
    private GuideAdapter adapter;
    private GridView grid;
    private TextView guideEmpty;
    private TextView[] tabViews;
    /** Pestaña que se muestra en la guía y sus canales (antes de buscar / filtrar). */
    private int guideTab;
    private List<M3u.Channel> guideList = new ArrayList<M3u.Channel>();
    private String[] guideNorm = new String[0];
    private LogoLoader logos;
    private GestureDetector gestures;
    private boolean gestureAllowed;

    /** Los canales de la pestaña activa: el cambio de canal recorre solo estos. */
    private List<M3u.Channel> channels = new ArrayList<M3u.Channel>();
    /** Todos los canales (lista principal + fuentes extra), con los repetidos unificados. */
    private List<M3u.Channel> allChannels = new ArrayList<M3u.Channel>();
    /** Todos, incluidos los que se ocultaron con la tecla roja (allChannels es esta lista sin los ocultos). */
    private List<M3u.Channel> fullChannels = new ArrayList<M3u.Channel>();
    /** Claves de los canales ocultos a mano (pref "hidden"). */
    private List<String> hidden = new ArrayList<String>();
    /** Lo último que se ocultó, para deshacerlo con otra roja enseguida. */
    private String lastHiddenKey;
    private long lastHiddenAt;
    /** Con qué listas se armó la guía la última vez: si no cambió nada, abrirla no rehace nada. */
    private List<M3u.Channel> guideFrom;
    private List<String> guideFavs;
    private List<String> guideRecents;
    /** Cambios de StreamProbe ya dibujados en la guía, y vueltas del refresco sin redibujar. */
    private int gridSeen = -1;
    private int gridIdle;
    private int activeTab = Tabs.ALL;
    private List<String> favorites = new ArrayList<String>();
    /** Fila "Favoritos" del inicio de Android TV: lo guardado la vez anterior y lo último que se mandó. */
    private List<HomeRow.Item> homeRowCache = new ArrayList<HomeRow.Item>();
    private List<HomeRow.Item> homeRowSent;
    private List<String> recents = new ArrayList<String>();
    private static final int MAX_RECENTS = 40;
    /** Dirección (la principal o una alternativa) del canal actual que se está usando. */
    private M3u.Channel playing;
    private M3u.Channel playingFor;
    private int variantIdx;
    private final StringBuilder digits = new StringBuilder();

    // canal anterior, reanudar, temporizador, diagnóstico
    private String lastRenderedKey;
    private String prevKey;
    private boolean waitingResume;
    /** El canal que se busca al cargar la lista (el último visto, o el de un aviso que se tocó). */
    private String resumeKey;
    /** Canal pedido desde la notificación de "Avisame cuando empiece", hasta que la lista esté cargada. */
    private String openKey;
    private boolean resumeFromReminder;
    private List<Reminders.Reminder> reminders = new ArrayList<Reminders.Reminder>();
    private long sleepAt;
    private boolean sleepWarned;
    private final java.util.ArrayDeque<String> diag = new java.util.ArrayDeque<String>();
    private final Map<String, String> srcStatus = new ConcurrentHashMap<String, String>();
    private volatile String baseStatus = "todavía no se cargó";
    private volatile String epgStatus = "todavía no se cargó";
    private volatile String healthStatus = "todavía no se cargó";
    private volatile java.util.Set<String> remoteDead = new java.util.HashSet<String>();
    private volatile String lastPlayerError = "";
    /** La lista principal (español de iptv-org, ya ordenada) y lo que se le suma de las otras fuentes. */
    private List<M3u.Channel> baseChannels = new ArrayList<M3u.Channel>();
    private final Map<String, List<M3u.Channel>> extraParsed = new ConcurrentHashMap<String, List<M3u.Channel>>();
    private int extrasGen;
    private boolean announceExtras;
    private static final long EXTRA_MAX_AGE_MS = 12L * 3600 * 1000;

    private int current = 0;
    private int direction = 1;
    private int token = 0;
    private int skipChain = 0;
    private int reconnects = 0;
    private int playerFailStreak = 0;
    private int bufferStartPos = 0;

    private boolean loading;
    private boolean resumed;
    private boolean surfaceReady;
    private boolean started;
    private boolean rendered;
    private boolean triedOriginal;
    private boolean statusRetry;
    private boolean searchOpen;
    private boolean hintShown;
    private boolean menuOpen;

    // ventana flotante (picture-in-picture)
    private boolean inPip;
    private boolean pipRequested;
    private int videoW;
    private int videoH;
    private SharedPreferences prefs;
    private BroadcastReceiver pipReceiver;

    // Chromecast
    private final CastController cast = CastController.shared();
    private boolean casting;
    private String castLoadedUrl;
    private int castFailStreak;
    private CastDiscovery discovery;
    private android.app.Dialog castDialog;
    private boolean updateQueued; // la búsqueda automática de actualización ya se programó en esta sesión
    private Update.Info pendingInstall; // APK bajado, esperando que Android dé permiso para instalar
    private TextView castSearchSub; // el texto bajo el título de la hoja de Chromecast, cambia mientras busca

    private MediaPlayer mp;
    private String curPlayUrl;

    // precarga del canal siguiente: un segundo reproductor ya preparado, sin imagen ni sonido
    private MediaPlayer pre;
    private M3u.Channel preFor;
    private M3u.Channel preVariant;
    private String preUrl;
    private boolean preReady;
    private int preW;
    private int preH;
    private int preTries;
    private static final long PRELOAD_DELAY_MS = 4000;
    private static final long PRELOAD_MAX_AGE_MS = 120000;

    private LinearLayout osdCard;
    private ImageView osdLogo;
    private TextView osdInfo;
    private TextView osdNow;

    // guía de programación (clave de canal => programas de las próximas horas)
    private volatile Map<String, List<Epg.Prog>> guide = new HashMap<String, List<Epg.Prog>>();
    private boolean epgRunning;
    private boolean epgForceNext;
    private static final long EPG_MAX_AGE_MS = 12L * 3600 * 1000;
    private static final long EPG_REPARSE_MS = 6L * 3600 * 1000;
    private final java.text.SimpleDateFormat hm = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault());
    private TextView osdExtra;

    // ------------------------------------------------------------------ temporizadores

    private final Runnable hideOsd = new Runnable() {
        @Override
        public void run() {
            osdCard.setVisibility(View.GONE);
            if (tsBar != null && !tsPaused) {
                tsBar.setVisibility(View.GONE);
            }
        }
    };

    private final Runnable digitsTask = new Runnable() {
        @Override
        public void run() {
            jumpToDigits();
        }
    };

    private final Runnable resumeTimeout = new Runnable() {
        @Override
        public void run() {
            if (waitingResume) { // el último canal no apareció a tiempo: se arranca con el primero
                waitingResume = false;
                if (resumeFromReminder) {
                    resumeFromReminder = false;
                    showOsd("El canal del aviso ya no está en la lista", false);
                }
                maybeStart();
            }
        }
    };

    private final Runnable sleepWarnTask = new Runnable() {
        @Override
        public void run() {
            if (sleepAt == 0) {
                return;
            }
            sleepWarned = true;
            showOsd("Se apaga en 1 minuto. " + (isTv ? "Apretá cualquier tecla" : "Tocá la pantalla") + " para seguir mirando.", true);
        }
    };

    private final Runnable sleepTask = new Runnable() {
        @Override
        public void run() {
            if (sleepAt == 0) {
                return;
            }
            sleepAt = 0;
            sleepWarned = false;
            log("Temporizador: se apagó la app");
            if (casting) {
                cast.stop();
            }
            releasePlayer();
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            finish();
        }
    };

    private final Runnable gridRefresh = new Runnable() {
        @Override
        public void run() {
            if (searchOpen) { // a medida que se verifican, los canales se marcan "sin señal" en la grilla
                // solo si cambió algo (o cada 30 s, por el "Ahora"): redibujar todo cada 3 s trababa el control en la tele
                int ch = probe.changes();
                if (ch != gridSeen || ++gridIdle >= 10) {
                    gridSeen = ch;
                    gridIdle = 0;
                    adapter.notifyDataSetChanged();
                }
                handler.postDelayed(this, 3000);
            }
        }
    };

    private final Runnable epgTask = new Runnable() {
        @Override
        public void run() {
            boolean force = epgForceNext;
            epgForceNext = false;
            refreshEpg(force);
        }
    };

    private final Runnable preloadTask = new Runnable() {
        @Override
        public void run() {
            startPreload();
        }
    };

    private final Runnable preloadExpire = new Runnable() {
        @Override
        public void run() {
            releasePre(); // un vivo preparado hace mucho ya quedó atrasado
        }
    };

    private final Runnable prepareTimeoutTask = new Runnable() {
        @Override
        public void run() {
            onPlayerFailure();
        }
    };

    private final Runnable renderTimeoutTask = new Runnable() {
        @Override
        public void run() {
            if (rendered) {
                return;
            }
            // Algunos reproductores no avisan "primer cuadro": si ya avanzó la reproducción, está andando.
            boolean progressing = false;
            try {
                progressing = mp != null && mp.isPlaying() && mp.getCurrentPosition() > 1500;
            } catch (Exception ignored) {
            }
            if (progressing) {
                onRendered();
            } else {
                onPlayerFailure();
            }
        }
    };

    private final Runnable bufferTimeoutTask = new Runnable() {
        @Override
        public void run() {
            // Algunos equipos avisan "cargando" pero nunca "listo": si el video avanzó, no pasa nada.
            if (rendered && playbackPosition() > bufferStartPos + 500) {
                setLoading(false);
                return;
            }
            onPlayerFailure();
        }
    };

    private final Runnable castLoadTimeoutTask = new Runnable() {
        @Override
        public void run() {
            onCastLoadFailed("sin respuesta");
        }
    };

    private final CastController.Listener castListener = new CastController.Listener() {
        @Override
        public void onReady(final String deviceName) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    onCastReady(deviceName);
                }
            });
        }

        @Override
        public void onPlaying() {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    onCastPlaying();
                }
            });
        }

        @Override
        public void onLoadFailed(final String why) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    onCastLoadFailed(why);
                }
            });
        }

        @Override
        public void onVolume(float level) {
        }

        @Override
        public void onClosed(final String reason) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    onCastClosed(reason);
                }
            });
        }
    };

    private final Runnable scanTask = new Runnable() {
        @Override
        public void run() {
            scanList(channels);
        }
    };

    // ------------------------------------------------------------------ ciclo de vida

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        isTv = getPackageManager().hasSystemFeature("android.software.leanback")
                || (getResources().getConfiguration().uiMode & Configuration.UI_MODE_TYPE_MASK)
                == Configuration.UI_MODE_TYPE_TELEVISION;

        probe = new StreamProbe(new File(getFilesDir(), "health.txt"),
                "stagefright/1.2 (Linux;Android " + Build.VERSION.RELEASE + ")", PROBE_BUDGET_MS);
        prefs = getSharedPreferences("tvcanales", MODE_PRIVATE);
        favorites = readKeys("favs");
        recents = readKeys("recent");
        hidden = readKeys("hidden");
        if (isTv && HomeChannel.supported(this)) {
            homeRowCache = HomeChannel.cached(this);
        }
        activeTab = prefs.getInt("tab", Tabs.ALL);
        if (activeTab < 0 || activeTab >= Tabs.NAMES.length) {
            activeTab = Tabs.ALL;
        }
        logos = new LogoLoader(getCacheDir(), dp(96));
        ReminderReceiver.reschedule(this); // las alarmas no sobreviven a un reinicio del equipo
        reminders = Reminders.decode(prefs.getString(ReminderReceiver.PREF, ""));
        openKey = keyFrom(getIntent());

        buildUi();
        registerPipReceiver();
        cast.setListener(castListener);
        if (cast.isReady()) { // se reabrió la app con una transmisión en curso
            casting = true;
            castLoadedUrl = cast.lastUrl();
            castPanel.setVisibility(View.VISIBLE);
            castTitle.setText("Transmitiendo a " + cast.deviceName());
        }
        gestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (inPip) {
                    return false;
                }
                goPrevious();
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (inPip) {
                    return false;
                }
                if (statusRetry) {
                    retry();
                } else {
                    showOsd(null, false);
                }
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null || e2 == null) {
                    return false;
                }
                float dx = e2.getX() - e1.getX();
                float dy = e2.getY() - e1.getY();
                if (Math.abs(dx) > dp(80) && Math.abs(dx) > Math.abs(dy) * 1.5f && Math.abs(vx) > dp(200)) {
                    changeChannel(dx < 0 ? 1 : -1); // deslizar hacia la izquierda = siguiente
                    return true;
                }
                return false;
            }
        });
    }

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        surface = new AspectSurface(this);
        surface.getHolder().addCallback(this);
        root.addView(surface, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));

        castPanel = new LinearLayout(this);
        castPanel.setOrientation(LinearLayout.VERTICAL);
        castPanel.setGravity(Gravity.CENTER);
        castPanel.setBackgroundColor(Color.BLACK);
        castPanel.setPadding(dp(24), dp(24), dp(24), dp(24));
        castPanel.setVisibility(View.GONE);
        castTitle = new TextView(this);
        castTitle.setTextColor(Color.WHITE);
        castTitle.setTextSize(isTv ? 30 : 22);
        castTitle.setTypeface(Typeface.DEFAULT_BOLD);
        castTitle.setGravity(Gravity.CENTER);
        castPanel.addView(castTitle);
        castSub = new TextView(this);
        castSub.setTextColor(Color.argb(200, 255, 255, 255));
        castSub.setTextSize(isTv ? 22 : 17);
        castSub.setGravity(Gravity.CENTER);
        castSub.setPadding(0, dp(10), 0, dp(10));
        castPanel.addView(castSub);
        TextView castHint = new TextView(this);
        castHint.setTextColor(Color.argb(140, 255, 255, 255));
        castHint.setTextSize(isTv ? 18 : 14);
        castHint.setGravity(Gravity.CENTER);
        castHint.setText(isTv ? "Arriba / abajo: canal   ·   Izquierda / derecha: volumen de la TV / Chromecast"
                : "Deslizá ← → para cambiar de canal\nLas teclas de volumen suben el volumen de la TV / Chromecast");
        castPanel.addView(castHint);
        TextView castStop = new TextView(this);
        castStop.setText("Dejar de transmitir");
        castStop.setTextColor(Color.WHITE);
        castStop.setTextSize(isTv ? 22 : 17);
        castStop.setBackgroundColor(Color.argb(90, 255, 255, 255));
        castStop.setPadding(dp(22), dp(12), dp(22), dp(12));
        castStop.setGravity(Gravity.CENTER);
        castStop.setClickable(true);
        castStop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopCasting();
            }
        });
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stopLp.topMargin = dp(26);
        castPanel.addView(castStop, stopLp);
        root.addView(castPanel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        spinner = new ProgressBar(this);
        spinner.setVisibility(View.GONE);
        root.addView(spinner, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER));

        // ficha del canal: logo + nombre + país / categoría / fuente / calidad + aviso
        osdCard = new LinearLayout(this);
        osdCard.setOrientation(LinearLayout.HORIZONTAL);
        osdCard.setGravity(Gravity.CENTER_VERTICAL);
        osdCard.setBackground(round(Color.argb(200, 16, 19, 25), 14));
        osdCard.setPadding(dp(12), dp(8), dp(16), dp(8));
        osdCard.setVisibility(View.GONE);
        osdLogo = new ImageView(this);
        osdLogo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(isTv ? 84 : 56), dp(isTv ? 64 : 42));
        logoLp.rightMargin = dp(12);
        osdCard.addView(osdLogo, logoLp);
        LinearLayout osdTexts = new LinearLayout(this);
        osdTexts.setOrientation(LinearLayout.VERTICAL);
        osd = new TextView(this);
        osd.setTextColor(Color.WHITE);
        osd.setTextSize(isTv ? 26 : 17);
        osd.setTypeface(Typeface.DEFAULT_BOLD);
        osdTexts.addView(osd);
        osdInfo = new TextView(this);
        osdInfo.setTextColor(Color.argb(210, 255, 255, 255));
        osdInfo.setTextSize(isTv ? 18 : 13);
        osdTexts.addView(osdInfo);
        osdNow = new TextView(this);
        osdNow.setTextColor(Color.rgb(150, 205, 255));
        osdNow.setTextSize(isTv ? 19 : 14);
        osdNow.setMaxLines(3);
        osdTexts.addView(osdNow);
        osdExtra = new TextView(this);
        osdExtra.setTextColor(Color.rgb(255, 214, 120));
        osdExtra.setTextSize(isTv ? 19 : 14);
        osdTexts.addView(osdExtra);
        osdCard.addView(osdTexts);
        osdCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSchedule();
            }
        });
        FrameLayout.LayoutParams osdLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.LEFT);
        osdLp.setMargins(dp(isTv ? 40 : 62), dp(isTv ? 30 : 24), dp(64), 0);
        root.addView(osdCard, osdLp);
        buildTimeshiftBar();

        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setTextSize(isTv ? 28 : 18);
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(24), 0, dp(24), 0);
        status.setVisibility(View.GONE);
        root.addView(status, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        searchIcon = new SearchIconView(this);
        searchIcon.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSearch();
            }
        });
        if (isTv) {
            searchIcon.setVisibility(View.GONE); // sin pantalla táctil no hay para qué
        }
        FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP | Gravity.RIGHT);
        iconLp.setMargins(0, dp(24), dp(12), 0);
        root.addView(searchIcon, iconLp);

        menuIcon = new MenuIconView(this);
        menuIcon.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openMenu();
            }
        });
        if (isTv) {
            menuIcon.setVisibility(View.GONE); // en la TV se abre con OK dos veces o con la tecla MENÚ
        }
        FrameLayout.LayoutParams menuLp = new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP | Gravity.LEFT);
        menuLp.setMargins(dp(12), dp(24), 0, 0);
        root.addView(menuIcon, menuLp);

        searchPanel = buildSearchPanel();
        root.addView(searchPanel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);
    }

    /** El canal que pide la notificación de un aviso, o null. */
    private static String keyFrom(Intent i) {
        if (i == null || !ReminderReceiver.ACTION_OPEN.equals(i.getAction())) {
            return null;
        }
        String k = i.getStringExtra(ReminderReceiver.EXTRA_KEY);
        return k == null || k.isEmpty() ? null : k;
    }

    /** Se tocó la notificación de un aviso con la app ya abierta. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String key = keyFrom(intent);
        if (key == null) {
            return;
        }
        if (allChannels.isEmpty()) {
            openKey = key; // se abre cuando termine de cargar la lista
            return;
        }
        openByKey(key);
    }

    private void openByKey(String key) {
        int idx = indexOfKey(channels, key, -1);
        if (idx < 0) {
            int a = indexOfKey(allChannels, key, -1);
            if (a < 0) {
                showOsd("El canal del aviso ya no está en la lista", false);
                return;
            }
            useTab(Tabs.ALL, allChannels.get(a));
            idx = current;
        }
        if (searchOpen) {
            closeSearch();
        }
        current = idx; // si la app estaba en segundo plano, arranca con este al volver
        direction = 1;
        skipChain = 0;
        statusRetry = false;
        hideStatus();
        go(idx);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (!updateQueued) {
            updateQueued = true;
            handler.postDelayed(updateTask, 20000); // después de que arranque el video, sin apurar a nadie
        }
        if (pendingInstall != null && canInstall()) { // volvió de darle el permiso a la app
            Update.Info i = pendingInstall;
            pendingInstall = null;
            launchInstaller(i);
        }
        if (channels.isEmpty()) {
            if (!loading) {
                loadPlaylist();
            }
        } else {
            maybeStart();
        }
    }

    @Override
    protected void onPause() {
        resumed = false;
        handler.removeCallbacks(hideOsd);
        if (!pipRequested && !inPip) { // en la ventana flotante el video tiene que seguir
            releasePlayer();
            started = false;
            stopTimeshift();
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                probe.save();
            }
        }).start();
        super.onPause();
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        // Al apretar Inicio: pasar a ventana flotante si el usuario lo pidió en el menú
        if (prefs != null && prefs.getBoolean("autoPip", false) && !casting && started && rendered
                && !searchOpen && !menuOpen && !inPip && pipSupported()) {
            enterFloating(false);
        }
    }

    @Override
    protected void onDestroy() {
        stopDiscovery();
        if (castDialog != null) {
            try {
                castDialog.dismiss();
            } catch (Exception ignored) {
            }
        }
        cast.setListener(null); // la transmisión sigue en el servicio, esta pantalla ya no escucha
        try {
            if (pipReceiver != null) {
                unregisterReceiver(pipReceiver);
            }
        } catch (Exception ignored) {
        }
        releasePlayer();
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && !searchOpen) {
            applyImmersive();
        }
    }

    private void applyImmersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override
    public void onBackPressed() {
        if (searchOpen) {
            closeSearch();
        } else {
            super.onBackPressed();
        }
    }

    // ------------------------------------------------------------------ superficie de video

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        surfaceReady = true;
        maybeStart();
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceReady = false;
        releasePlayer();
        started = false;
    }

    private void maybeStart() {
        if (resumed && surfaceReady && !channels.isEmpty() && !started && !waitingResume) {
            go(current);
        }
    }

    // ------------------------------------------------------------------ gestos y teclas

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (!searchOpen && !inPip) {
            if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                gestureAllowed = !touchesIcon(searchIcon, ev) && !touchesIcon(menuIcon, ev) && !touchesIcon(osdCard, ev)
                        && !touchesIcon(tsBar, ev); // la barra de pausa: sus toques no cambian de canal
            }
            if (gestureAllowed) {
                gestures.onTouchEvent(ev);
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    private boolean touchesIcon(View icon, MotionEvent ev) {
        if (icon.getVisibility() != View.VISIBLE) {
            return false;
        }
        int[] loc = new int[2];
        icon.getLocationOnScreen(loc);
        Rect r = new Rect(loc[0], loc[1], loc[0] + icon.getWidth(), loc[1] + icon.getHeight());
        int slop = dp(8);
        r.inset(-slop, -slop);
        return r.contains((int) ev.getRawX(), (int) ev.getRawY());
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        if (searchOpen && remoteArrange(e)) {
            return true;
        }
        int colorKey = TvKeys.action(code);
        if (colorKey != TvKeys.NONE) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                onColorKey(colorKey);
            }
            return true;
        }
        if (casting && !searchOpen && (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                changeVolume(code == KeyEvent.KEYCODE_VOLUME_UP ? 1 : -1);
            }
            return true; // con Chromecast, el volumen es el del Chromecast
        }
        if (!searchOpen && e.getAction() == KeyEvent.ACTION_DOWN) {
            boolean firstPress = e.getRepeatCount() == 0;
            int digit = -1;
            if (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) {
                digit = code - KeyEvent.KEYCODE_0;
            } else if (code >= KeyEvent.KEYCODE_NUMPAD_0 && code <= KeyEvent.KEYCODE_NUMPAD_9) {
                digit = code - KeyEvent.KEYCODE_NUMPAD_0;
            }
            if (digit >= 0) {
                if (firstPress) {
                    onDigit(digit);
                }
                return true;
            }
            switch (e.getKeyCode()) {
                case KeyEvent.KEYCODE_MENU:
                    if (firstPress) {
                        openMenu();
                    }
                    return true;

                case KeyEvent.KEYCODE_LAST_CHANNEL:
                    if (firstPress) {
                        goPrevious();
                    }
                    return true;

                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                case KeyEvent.KEYCODE_MEDIA_PAUSE:
                case KeyEvent.KEYCODE_MEDIA_PLAY:
                    if (firstPress) {
                        int k = e.getKeyCode();
                        if (k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || (k == KeyEvent.KEYCODE_MEDIA_PAUSE) != tsPaused) {
                            tsTogglePause();
                        }
                    }
                    return true;

                case KeyEvent.KEYCODE_MEDIA_REWIND:
                    if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() % 4 == 0) {
                        tsJump(-30);
                    }
                    return true;

                case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                    if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() % 4 == 0) {
                        tsJump(30);
                    }
                    return true;

                case KeyEvent.KEYCODE_INFO:
                    if (firstPress) {
                        showSchedule();
                    }
                    return true;

                case KeyEvent.KEYCODE_GUIDE:
                case KeyEvent.KEYCODE_SEARCH:
                    if (firstPress) {
                        openSearch();
                    }
                    return true;

                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_CHANNEL_UP:
                case KeyEvent.KEYCODE_PAGE_UP:
                case KeyEvent.KEYCODE_MEDIA_NEXT:
                    if (firstPress) {
                        changeChannel(1);
                    }
                    return true;

                case KeyEvent.KEYCODE_DPAD_DOWN:
                case KeyEvent.KEYCODE_CHANNEL_DOWN:
                case KeyEvent.KEYCODE_PAGE_DOWN:
                case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                    if (firstPress) {
                        changeChannel(-1);
                    }
                    return true;

                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    changeVolume(1);
                    return true;

                case KeyEvent.KEYCODE_DPAD_LEFT:
                    changeVolume(-1);
                    return true;

                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_NUMPAD_ENTER:
                    if (firstPress) {
                        if (statusRetry) {
                            retry();
                        } else if (tsPaused) {
                            tsTogglePause(); // en pausa, OK sigue mirando
                        } else if (isTv) {
                            openMenu(); // en la tele, OK abre el menú de una (antes había que apretarlo dos veces)
                        } else {
                            showOsd(null, false);
                        }
                    }
                    return true;

                default:
                    break;
            }
        }
        return super.dispatchKeyEvent(e);
    }

    private void changeChannel(int delta) {
        if (channels.isEmpty()) {
            return;
        }
        direction = delta > 0 ? 1 : -1;
        skipChain = 0;
        statusRetry = false;
        openInYoutube = null;
        hideStatus();
        go(current + delta);
    }

    private void retry() {
        statusRetry = false;
        hideStatus();
        if (openInYoutube != null) {
            String link = openInYoutube;
            openInYoutube = null;
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(link)));
            } catch (Exception e) {
                toast("No encontré la app de YouTube en este equipo");
            }
            return;
        }
        skipChain = 0;
        if (channels.isEmpty()) {
            if (!loading) {
                loadPlaylist();
            }
        } else {
            for (M3u.Channel v : variants(channels.get(current))) {
                probe.forget(v.url);
            }
            go(current);
        }
    }

    // ------------------------------------------------------------------ pestañas, favoritos, recientes

    private List<String> readKeys(String name) {
        List<String> out = new ArrayList<String>();
        String raw = prefs.getString(name, "");
        for (String k : raw.split("\n")) {
            if (k.length() > 0) {
                out.add(k);
            }
        }
        return out;
    }

    private void writeKeys(String name, List<String> keys) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < keys.size(); i++) {
            if (i > 0) {
                b.append('\n');
            }
            b.append(keys.get(i));
        }
        prefs.edit().putString(name, b.toString()).apply();
        if ("favs".equals(name)) {
            syncHomeRow();
        }
    }

    /** Deja la fila "Favoritos" del inicio de la tele igual que los favoritos (en segundo plano; solo si cambió algo). */
    private void syncHomeRow() {
        if (!isTv || !HomeChannel.supported(this)) {
            return;
        }
        List<M3u.Channel> favs = Tabs.build(Tabs.FAVORITES, allChannels, favorites, recents);
        Map<String, HomeRow.Item> found = new HashMap<String, HomeRow.Item>();
        for (int i = 0; i < favs.size(); i++) {
            M3u.Channel c = favs.get(i);
            String k = Sources.keyOf(c);
            found.put(k, new HomeRow.Item(k, c.name, c.logo));
        }
        List<HomeRow.Item> want = HomeRow.wanted(favorites, found, homeRowCache);
        if (HomeRow.same(want, homeRowSent)) {
            return;
        }
        homeRowSent = want;
        homeRowCache = want;
        HomeChannel.post(this, want);
    }

    private boolean isFavorite(M3u.Channel c) {
        return favorites.contains(Sources.keyOf(c));
    }

    private void toggleFavorite(M3u.Channel c) {
        String k = Sources.keyOf(c);
        List<String> l = new ArrayList<String>(favorites);
        boolean added = !l.remove(k);
        if (added) {
            l.add(k);
        }
        favorites = l;
        writeKeys("favs", l);
        toast(added ? "★ " + c.name + " agregado a favoritos" : c.name + " quitado de favoritos");
    }

    private void addRecent(M3u.Channel c) {
        recents = Tabs.pushFront(recents, Sources.keyOf(c), MAX_RECENTS);
        writeKeys("recent", recents);
    }

    /** La lista completa cambió (carga, actualización, fuentes nuevas): rehace la pestaña sin mover el canal actual. */
    private void setAll(List<M3u.Channel> unified) {
        // las señales de noticias por YouTube (C5N, LN+, Crónica…) y los canales de streaming van siempre
        fullChannels = Streaming.withStreaming(Streaming.withLiveNews(unified));
        allChannels = TvKeys.withoutKeys(fullChannels, hidden); // los ocultos con la tecla roja no aparecen en ningún lado
        syncHomeRow();
        M3u.Channel keep = channels.isEmpty() ? null : channels.get(Math.min(current, channels.size() - 1));
        int want = prefs.getInt("tab", Tabs.ALL);
        if (want != activeTab && want >= 0 && want < Tabs.NAMES.length) {
            // la pestaña elegida estaba vacía (sus canales vienen de otra fuente): se vuelve a ella cuando ya no lo está,
            // siempre que el canal que se está mirando también esté ahí
            List<M3u.Channel> w = buildTab(want, keep);
            if (!w.isEmpty() && (keep == null || !started || indexOfKey(w, Sources.keyOf(keep), -1) >= 0)) {
                activeTab = want;
            }
        }
        List<M3u.Channel> l = buildTab(activeTab, keep);
        if (l.isEmpty()) { // por ejemplo "Favoritos" sin ninguno todavía
            activeTab = Tabs.ALL;
            l = buildTab(Tabs.ALL, keep);
        }
        channels = l;
        current = keep == null ? 0 : Math.max(0, indexOfKey(l, Sources.keyOf(keep), Math.min(current, l.size() - 1)));
    }

    /** Pasa a la pestaña [tab] parado en [keep]. */
    private void useTab(int tab, M3u.Channel keep) {
        List<M3u.Channel> l = buildTab(tab, keep);
        if (l.isEmpty()) {
            return;
        }
        activeTab = tab;
        prefs.edit().putInt("tab", tab).apply();
        channels = l;
        current = keep == null ? 0 : Math.max(0, indexOfKey(l, Sources.keyOf(keep), 0));
    }

    private boolean hideDead() {
        return prefs.getBoolean("hideDead", true);
    }

    /** Sin señal: todas sus direcciones fallaron acá, o nunca se probaron acá y el chequeo de IPTV4FREE dice que fallan. */
    private boolean isDead(M3u.Channel c) {
        if (Streaming.liveOnly(c)) {
            return false; // streaming y noticias por YouTube no se ocultan nunca: que no estén en vivo ahora no quiere decir que no anden
        }
        java.util.Set<String> remote = remoteDead;
        for (M3u.Channel v : variants(c)) {
            int st = probe.state(v.url);
            if (st == StreamProbe.ALIVE || st == StreamProbe.UNKNOWN && !remote.contains(v.url)) {
                return false;
            }
        }
        return true;
    }

    /** Los canales de una pestaña, sin los caídos si así se eligió (salvo [keep], que se está mirando). */
    private List<M3u.Channel> buildTab(int tab, M3u.Channel keep) {
        List<M3u.Channel> l = Tabs.build(tab, allChannels, favorites, recents);
        if (!hideDead() || tab == Tabs.FAVORITES || tab == Tabs.RECENT) {
            return l;
        }
        String keepKey = keep == null ? null : Sources.keyOf(keep);
        List<M3u.Channel> out = new ArrayList<M3u.Channel>(l.size());
        for (int i = 0; i < l.size(); i++) {
            M3u.Channel c = l.get(i);
            if (!isDead(c) || keepKey != null && Sources.keyOf(c).equals(keepKey)) {
                out.add(c);
            }
        }
        return out.isEmpty() ? l : out;
    }

    /** Verifica en segundo plano (de a poco, sin apurar a nadie) los primeros canales de una lista. */
    private void scanList(List<M3u.Channel> l) {
        int n = Math.min(l.size(), 300);
        boolean meter = metered();
        for (int i = 0; i < n; i++) {
            M3u.Channel c = l.get(i);
            if (meter && Streaming.isLivePage(c.url)) {
                continue; // la página de YouTube pesa: con datos móviles se mira solo al elegir el canal
            }
            probe.scan(c.url, c.headers);
        }
    }

    /** Vuelve al canal que se estaba mirando antes (doble toque, tecla "último canal" o menú). */
    private void goPrevious() {
        if (prevKey == null || allChannels.isEmpty()) {
            showOsd("Todavía no hay un canal anterior", false);
            return;
        }
        int idx = indexOfKey(channels, prevKey, -1);
        if (idx < 0) {
            int a = indexOfKey(allChannels, prevKey, -1);
            if (a < 0) {
                showOsd("El canal anterior ya no está en la lista", false);
                return;
            }
            useTab(Tabs.ALL, allChannels.get(a));
            idx = current;
        }
        direction = idx >= current ? 1 : -1;
        skipChain = 0;
        statusRetry = false;
        hideStatus();
        go(idx);
    }

    // ------------------------------------------------------------------ temporizador de apagado

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        if (sleepWarned) { // tocó algo en el último minuto: sigue mirando
            cancelSleep();
            toast("Temporizador cancelado");
            showOsd(null, false);
        }
    }

    private void setSleep(int minutes) {
        cancelSleep();
        if (minutes <= 0) {
            return;
        }
        long ms = minutes * 60000L;
        sleepAt = System.currentTimeMillis() + ms;
        handler.postDelayed(sleepWarnTask, ms - 60000L);
        handler.postDelayed(sleepTask, ms);
        log("Temporizador: " + minutes + " min");
        toast("La app se apaga en " + minutes + " minutos");
    }

    private void cancelSleep() {
        sleepAt = 0;
        sleepWarned = false;
        handler.removeCallbacks(sleepWarnTask);
        handler.removeCallbacks(sleepTask);
    }

    private void pickSleep() {
        final int[] mins = {15, 30, 60, 90, 120};
        final android.app.Dialog[] d = new android.app.Dialog[1];
        LinearLayout box = sheetBox();
        sheetTitle(box, "⏰  Temporizador de apagado", sleepAt > 0 ? "Se apaga en "
                + Math.max(1, (sleepAt - System.currentTimeMillis()) / 60000) + " minutos" : "La app se cierra sola al terminar");
        sectionLabel(box, "Apagar en");
        List<View> tiles = new ArrayList<View>();
        for (int i = 0; i < mins.length; i++) {
            final int m = mins[i];
            tiles.add(tile(m < 60 ? "🕐" : m < 120 ? "🕑" : "🕓", m < 60 ? m + " min" : m / 60 + (m % 60 == 0 ? "" : ",5") + " h",
                    true, new Runnable() {
                        @Override
                        public void run() {
                            d[0].dismiss();
                            setSleep(m);
                        }
                    }));
        }
        tiles.add(tile("🚫", sleepAt > 0 ? "Cancelar" : "Sin timer", true, new Runnable() {
            @Override
            public void run() {
                d[0].dismiss();
                if (sleepAt > 0) {
                    toast("Temporizador cancelado");
                }
                cancelSleep();
            }
        }));
        tileGrid(box, tiles);
        d[0] = sheet(box, false);
        if (isTv) {
            tiles.get(0).requestFocus();
        }
    }

    // ------------------------------------------------------------------ diagnóstico

    private final java.text.SimpleDateFormat logFmt = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault());

    /** Anota un evento para la pantalla de diagnóstico (se puede llamar desde cualquier hilo). */
    private void log(String event) {
        synchronized (diag) {
            diag.addFirst(logFmt.format(new java.util.Date()) + "  " + event);
            while (diag.size() > 40) {
                diag.removeLast();
            }
        }
    }

    private static String age(File f) {
        if (!f.exists()) {
            return "sin copia";
        }
        long min = Math.max(0, (System.currentTimeMillis() - f.lastModified()) / 60000);
        String a = min < 60 ? min + " min" : min / 60 + " h";
        return String.format(java.util.Locale.ROOT, "%.1f MB, de hace %s", f.length() / 1048576.0, a);
    }

    private String diagText() {
        StringBuilder b = new StringBuilder();
        String ver = "?";
        try {
            ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        b.append("TV Canales ").append(ver).append(" · Android ").append(Build.VERSION.RELEASE).append(" · ")
                .append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(isTv ? " (TV)" : "").append('\n');
        String net = "sin conexión";
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm == null ? null : cm.getActiveNetworkInfo();
            if (ni != null && ni.isConnected()) {
                net = ni.getTypeName() + (cm.isActiveNetworkMetered() ? " (con límite de datos)" : "");
            }
        } catch (Exception ignored) {
        }
        b.append("Red: ").append(net).append(probe.looksOffline() ? " · parece sin internet" : "").append("\n\n");

        b.append("LISTAS\n");
        b.append("· Principal (iptv-org español): ").append(baseStatus).append('\n');
        for (Sources.Source src : Sources.ALL) {
            String st = sourceOn(src) ? srcStatus.get(src.id) : "apagada";
            b.append("· ").append(src.label).append(src.id.equals("iptvorg_ar") ? " (Argentina)" : "")
                    .append(src.id.equals("iptvorg") ? " (todo)" : "").append(": ")
                    .append(st == null ? "cargando…" : st).append('\n');
        }
        int dead = 0;
        int alive = 0;
        int alts = 0;
        for (int i = 0; i < allChannels.size(); i++) {
            M3u.Channel c = allChannels.get(i);
            alts += c.alts.size();
            if (isDead(c)) {
                dead++;
            } else {
                for (M3u.Channel v : variants(c)) {
                    if (probe.state(v.url) == StreamProbe.ALIVE) {
                        alive++;
                        break;
                    }
                }
            }
        }
        b.append("Canales: ").append(allChannels.size()).append(" (más ").append(alts).append(" señales alternativas)\n");
        b.append("Verificados andando: ").append(alive).append(" · sin señal: ").append(dead)
                .append(" · sin verificar: ").append(allChannels.size() - alive - dead)
                .append(hideDead() ? " · los sin señal están ocultos" : "").append('\n');
        b.append("Chequeos diarios: ").append(healthStatus).append("\n");
        b.append("Pestañas:");
        for (int t : tabOrder) {
            b.append(' ').append(Tabs.NAMES[t]).append(' ').append(Tabs.build(t, allChannels, favorites, recents).size());
            b.append(t == Tabs.ALL ? "" : " ·");
        }
        b.append("\n\nGUÍA DE PROGRAMACIÓN\n").append(epgStatus).append('\n');
        for (String[] src : Epg.SOURCES) {
            b.append("· ").append(src[1]).append(": ").append(age(new File(getFilesDir(), "epg_" + src[0] + ".xml.gz"))).append('\n');
        }

        b.append("\nAHORA\n");
        if (!channels.isEmpty()) {
            M3u.Channel c = channels.get(current);
            M3u.Channel v = playing != null && playingFor == c ? playing : c;
            String host = "";
            try {
                host = new URL(v.url).getHost();
            } catch (Exception ignored) {
            }
            b.append(Tabs.NAMES[activeTab]).append(' ').append(current + 1).append('/').append(channels.size()).append(": ")
                    .append(c.name).append('\n');
            b.append("Señal ").append(variantIdx + 1).append('/').append(variants(c).size()).append(" · ")
                    .append(v.source.length() > 0 ? v.source : Sources.BASE_LABEL).append(" · ").append(host)
                    .append(videoH > 0 && rendered ? " · " + videoW + "x" + videoH : "").append('\n');
            b.append("Guía: ").append(progsOf(c) == null ? "no" : "sí").append('\n');
        }
        b.append("Precarga: ").append(pre != null && preFor != null ? (preReady ? "lista: " : "preparando: ") + preFor.name
                : Preload.idleLabel(preloadOn(), metered())).append('\n');
        if (sleepAt > 0) {
            b.append("Temporizador: se apaga en ").append(Math.max(1, (sleepAt - System.currentTimeMillis()) / 60000)).append(" min\n");
        }
        if (lastPlayerError.length() > 0) {
            b.append("Último error del reproductor: ").append(lastPlayerError).append('\n');
        }
        b.append("\nÚLTIMOS EVENTOS\n");
        synchronized (diag) {
            for (String l : diag) {
                b.append(l).append('\n');
            }
        }
        return b.toString();
    }

    private void showDiag() {
        final String text = diagText();
        final android.app.Dialog[] d = new android.app.Dialog[1];
        LinearLayout box = sheetBox();
        sheetTitle(box, "📊  Estado y diagnóstico", "Qué anda y qué no. Podés mandárselo a quien te ayude");
        List<View> tiles = new ArrayList<View>();
        tiles.add(tile("📤", "Compartir", true, new Runnable() {
            @Override
            public void run() {
                d[0].dismiss();
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_SUBJECT, "TV Canales: diagnóstico");
                i.putExtra(Intent.EXTRA_TEXT, text);
                try {
                    startActivity(Intent.createChooser(i, "Compartir diagnóstico"));
                } catch (Exception e) {
                    copyText(text);
                }
            }
        }));
        tiles.add(tile("📋", "Copiar", true, new Runnable() {
            @Override
            public void run() {
                d[0].dismiss();
                copyText(text);
            }
        }));
        tiles.add(tile("✖️", "Cerrar", true, new Runnable() {
            @Override
            public void run() {
                d[0].dismiss();
            }
        }));
        sectionLabel(box, "Acciones");
        tileGrid(box, tiles);
        sectionLabel(box, "Detalle");
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.argb(225, 255, 255, 255));
        tv.setTextSize(isTv ? 15 : 12);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setPadding(dp(14), dp(12), dp(14), dp(12));
        tv.setTextIsSelectable(!isTv);
        if (isTv) { // con el control remoto, el texto toma el foco y la hoja baja de a poco
            tv.setFocusable(true);
            tv.setBackground(pressable(TILE, 14));
        } else {
            tv.setBackground(round(TILE, 14));
        }
        box.addView(tv);
        d[0] = sheet(box, false);
        if (isTv) {
            tiles.get(0).requestFocus();
        }
    }

    private void copyText(String text) {
        try {
            android.content.ClipboardManager cb = (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cb.setPrimaryClip(android.content.ClipData.newPlainText("TV Canales", text));
            toast("Diagnóstico copiado: pegalo en un mensaje");
        } catch (Exception e) {
            toast("No se pudo copiar");
        }
    }

    private static int indexOfKey(List<M3u.Channel> l, String key, int fallback) {
        for (int i = 0; i < l.size(); i++) {
            if (Sources.keyOf(l.get(i)).equals(key)) {
                return i;
            }
        }
        return fallback;
    }

    private static List<M3u.Channel> variants(M3u.Channel c) {
        List<M3u.Channel> l = new ArrayList<M3u.Channel>(1 + c.alts.size());
        l.add(c);
        l.addAll(c.alts);
        return l;
    }

    private void onDigit(int d) {
        if (channels.isEmpty()) {
            return;
        }
        if (digits.length() >= 4) {
            digits.setLength(0);
        }
        digits.append(d);
        showOsd("Ir al canal " + digits + "…", true);
        handler.removeCallbacks(digitsTask);
        handler.postDelayed(digitsTask, 1600);
    }

    private void jumpToDigits() {
        int n;
        try {
            n = Integer.parseInt(digits.toString());
        } catch (NumberFormatException e) {
            n = 0;
        }
        digits.setLength(0);
        if (n < 1 || n > channels.size()) {
            showOsd("No hay canal " + n + " en " + Tabs.NAMES[activeTab] + " (hay " + channels.size() + ")", false);
            return;
        }
        direction = n - 1 >= current ? 1 : -1;
        skipChain = 0;
        statusRetry = false;
        hideStatus();
        go(n - 1);
    }

    private void changeVolume(int delta) {
        if (casting) {
            float v = cast.changeVolume(delta * 0.05f);
            if (v >= 0f) {
                showOsd("Volumen de " + cast.deviceName() + " " + Math.round(v * 100) + "%", false);
            }
            return;
        }
        if (audio == null) {
            return;
        }
        if (audio.isVolumeFixed()) {
            showOsd("Volumen fijo: usá el control remoto del TV", false);
            return;
        }
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                delta > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, 0);
        int v = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        showOsd("Volumen " + v + " / " + max, false);
    }

    // ------------------------------------------------------------------ lista de canales

    private void loadPlaylist() {
        loading = true;
        statusRetry = false;
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean delivered = false;

                // 1) Lista guardada: sirve para arrancar al instante
                List<M3u.Channel> cached = M3u.parse(readCache());
                if (!cached.isEmpty()) {
                    final ChannelOrder.Result r = ChannelOrder.arrange(cached);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            onPlaylistLoaded(r);
                        }
                    });
                    delivered = true;
                } else {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            showStatus("Cargando canales…");
                        }
                    });
                }

                // 2) Lista actualizada: se guarda para la próxima vez (y se usa ahora si no había nada guardado)
                try {
                    String text = download(PLAYLIST_URL);
                    List<M3u.Channel> fresh = M3u.parse(text);
                    if (!fresh.isEmpty()) {
                        writeCache(text);
                        if (!delivered) {
                            final ChannelOrder.Result r = ChannelOrder.arrange(fresh);
                            handler.post(new Runnable() {
                                @Override
                                public void run() {
                                    onPlaylistLoaded(r);
                                }
                            });
                            delivered = true;
                        }
                    }
                } catch (Exception ignored) {
                    // sin internet o servidor caído
                }

                if (!delivered) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            onPlaylistLoaded(null);
                        }
                    });
                }
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        loading = false;
                    }
                });
            }
        }).start();
    }

    private void onPlaylistLoaded(ChannelOrder.Result r) {
        if (r == null || r.channels.isEmpty()) {
            baseStatus = "no se pudo cargar";
            log("Lista principal: no se pudo cargar");
            statusRetry = true;
            showStatus("No se pudo cargar la lista de canales.\n"
                    + "Revisá la conexión a internet. " + tapOrOk() + " para reintentar.");
            return;
        }
        baseChannels = r.channels;
        channels = new ArrayList<M3u.Channel>();
        setAll(Sources.unify(r.channels));
        baseStatus = r.channels.size() + " canales";
        log("Lista principal: " + r.channels.size() + " canales");
        current = 0; // el primero de la pestaña (en "Todo" y "Argentina": El Trece)…
        boolean fromReminder = openKey != null; // …salvo que se haya tocado un aviso…
        String want = fromReminder ? openKey
                : prefs.getBoolean("resumeLast", true) && !recents.isEmpty() ? recents.get(0) : null; // …o el último visto
        openKey = null;
        if (!started && !casting && want != null) {
            String last = want;
            int idx = indexOfKey(channels, last, -1);
            if (idx >= 0) {
                current = idx;
            } else {
                int a = indexOfKey(allChannels, last, -1);
                if (a >= 0) {
                    useTab(Tabs.ALL, allChannels.get(a));
                } else { // puede venir de otra fuente, que se carga enseguida
                    resumeKey = last;
                    resumeFromReminder = fromReminder;
                    waitingResume = true;
                    handler.postDelayed(resumeTimeout, 6000);
                }
            }
        }
        String castUrl = casting ? cast.lastUrl() : null;
        if (castUrl != null) { // la transmisión sigue con el canal que estaba
            for (int i = 0; i < channels.size(); i++) {
                for (M3u.Channel v : variants(channels.get(i))) {
                    if (v.url.equals(castUrl)) {
                        current = i;
                        castLoadedUrl = castUrl;
                        break;
                    }
                }
            }
        }
        hideStatus();
        maybeStart();
        handler.postDelayed(scanTask, 2500);
        loadExtras(false);
    }

    private String download(String address) throws IOException {
        return download(address, null);
    }

    /** [accept] = cabecera Accept (o null). */
    private String download(String address, String accept) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(20000);
        c.setUseCaches(false);
        c.setRequestProperty("User-Agent", "TVCanales/4.2");
        if (accept != null) {
            c.setRequestProperty("Accept", accept);
        }
        try {
            if (c.getResponseCode() != 200) {
                throw new IOException("HTTP " + c.getResponseCode());
            }
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            in.close();
            return out.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    private File cacheFile() {
        return new File(getFilesDir(), "spa.m3u");
    }

    // ------------------------------------------------------------------ guía de programación

    /** Baja las guías si hace falta (cada 12 h; con datos móviles, solo si no hay o son muy viejas) y las lee. */
    private void refreshEpg(final boolean force) {
        if (epgRunning || allChannels.isEmpty()) {
            return;
        }
        epgRunning = true;
        final List<M3u.Channel> snap = allChannels;
        boolean pluto = false;
        for (Sources.Source src : Sources.ALL) {
            if (src.pluto && sourceOn(src)) {
                pluto = true;
            }
        }
        final boolean plutoOn = pluto;
        new Thread(new Runnable() {
            @Override
            public void run() {
                Thread.currentThread().setPriority(Thread.MIN_PRIORITY);
                List<File> files = new ArrayList<File>();
                boolean meter = metered();
                for (String[] src : Epg.SOURCES) {
                    if (src[0].equals("pluto") && !plutoOn) {
                        continue;
                    }
                    File f = new File(getFilesDir(), "epg_" + src[0] + ".xml.gz");
                    long age = f.exists() ? System.currentTimeMillis() - f.lastModified() : Long.MAX_VALUE;
                    boolean want = force || age > EPG_MAX_AGE_MS && (!meter || !f.exists() || age > 4 * EPG_MAX_AGE_MS);
                    if (want) {
                        String err = downloadToFile(src[2], f);
                        log("Guía " + src[1] + (err == null ? ": bajada (" + age(f) + ")" : ": no se pudo bajar (" + err + ")"));
                    }
                    if (f.exists()) {
                        files.add(f);
                    }
                }
                // chequeos diarios (chicos): el de IPTV4FREE y la revisión nocturna propia (.github/workflows)
                java.util.Set<String> deadSet = new java.util.HashSet<String>();
                StringBuilder hs = new StringBuilder();
                String[][] checks = {
                    {RemoteHealth.URL, "i4f_health.json", "IPTV4FREE"},
                    {Nightly.HEALTH_URL, "noche_health.json", "Revisión nocturna"},
                };
                for (String[] chk : checks) {
                    File hf = new File(getFilesDir(), chk[1]);
                    long hAge = hf.exists() ? System.currentTimeMillis() - hf.lastModified() : Long.MAX_VALUE;
                    if (force || hAge > EPG_MAX_AGE_MS) {
                        downloadToFile(chk[0], hf);
                    }
                    RemoteHealth rh = hf.exists() ? RemoteHealth.parse(readFile(hf)) : null;
                    if (hs.length() > 0) {
                        hs.append(" · ");
                    }
                    if (rh == null) {
                        hs.append(chk[2]).append(": no disponible");
                        continue;
                    }
                    long nowH = System.currentTimeMillis();
                    int known = 0;
                    int bad = 0;
                    for (M3u.Channel c : snap) {
                        for (M3u.Channel v : variants(c)) {
                            Boolean w = rh.works(v.url, nowH);
                            if (w != null) {
                                known++;
                                if (!w && deadSet.add(v.url)) {
                                    bad++;
                                }
                            }
                        }
                    }
                    hs.append(chk[2]).append(": ").append(known).append(" direcciones chequeadas, ").append(bad)
                            .append(" caídas (").append(Math.max(0, (nowH - rh.checked) / 3600000)).append(" h)");
                }
                remoteDead = deadSet;
                healthStatus = hs.toString();
                long t0 = System.currentTimeMillis();
                Map<String, List<Epg.Prog>> m = new HashMap<String, List<Epg.Prog>>();
                if (!files.isEmpty()) {
                    Epg.Wanted w = Epg.wanted(snap);
                    long now = System.currentTimeMillis();
                    for (File f : files) {
                        Reader r = null;
                        try {
                            r = Epg.open(new FileInputStream(f));
                            Epg.parse(r, w, now - 4 * 3600000L, now + 30 * 3600000L, m);
                        } catch (Exception ignored) {
                            // archivo roto: se usa lo que haya de las otras guías
                        } finally {
                            if (r != null) {
                                try {
                                    r.close();
                                } catch (IOException ignored) {
                                }
                            }
                        }
                    }
                }
                epgStatus = m.size() + " canales con programación (leída en "
                        + (System.currentTimeMillis() - t0) / 1000.0 + " s)";
                log("Guía: " + m.size() + " canales con programación");
                final Map<String, List<Epg.Prog>> result = m;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        epgRunning = false;
                        if (!result.isEmpty() || guide.isEmpty()) {
                            guide = result;
                        }
                        onGuideLoaded();
                        handler.removeCallbacks(epgTask);
                        handler.postDelayed(epgTask, EPG_REPARSE_MS);
                    }
                });
            }
        }).start();
    }

    private void onGuideLoaded() {
        if (searchOpen) {
            adapter.notifyDataSetChanged();
        }
        if (osdCard.getVisibility() == View.VISIBLE && !channels.isEmpty()) {
            String line = nowLine(channels.get(current));
            osdNow.setText(line == null ? "" : line);
            osdNow.setVisibility(line == null ? View.GONE : View.VISIBLE);
        }
    }

    /** Baja un archivo grande directo al disco (sin pasar por memoria). Solo lo reemplaza si bajó bien. */
    /** null si bajó bien; si no, el motivo. */
    private static String downloadToFile(String address, File dest) {
        File tmp = new File(dest.getPath() + ".tmp");
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(address).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "TVCanales/2.0");
            if (c.getResponseCode() != 200) {
                return "HTTP " + c.getResponseCode();
            }
            InputStream in = c.getInputStream();
            FileOutputStream out = new FileOutputStream(tmp);
            byte[] buf = new byte[65536];
            long total = 0;
            int n;
            try {
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    total += n;
                    if (total > 120L * 1024 * 1024) {
                        throw new IOException("demasiado grande");
                    }
                }
            } finally {
                out.close();
                in.close();
            }
            if (total < 200) {
                tmp.delete();
                return "archivo vacío";
            }
            if (!tmp.renameTo(dest)) {
                tmp.delete();
                return "no se pudo guardar";
            }
            return null;
        } catch (Exception e) {
            tmp.delete();
            return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        } finally {
            if (c != null) {
                c.disconnect();
            }
        }
    }

    private List<Epg.Prog> progsOf(M3u.Channel c) {
        return guide.get(Sources.keyOf(c));
    }

    /** "Ahora: … · quedan 20 min" y "Después: 21:30 …", o null si no hay guía para el canal. */
    private String nowLine(M3u.Channel c) {
        long now = System.currentTimeMillis();
        Epg.Prog[] nn = Epg.nowNext(progsOf(c), now);
        if (nn[0] == null && nn[1] == null) {
            return null;
        }
        StringBuilder b = new StringBuilder();
        if (nn[0] != null) {
            long left = Math.max(1, (nn[0].stop - now + 59999) / 60000);
            b.append("Ahora: ").append(nn[0].title).append(" · quedan ").append(left).append(" min");
        }
        if (nn[1] != null) {
            if (b.length() > 0) {
                b.append('\n');
            }
            b.append("Después: ").append(hm.format(new java.util.Date(nn[1].start))).append(' ').append(nn[1].title);
        }
        return b.toString();
    }

    /** La programación del canal actual: lo de ahora con su descripción y lo que sigue. */
    private void showSchedule() {
        if (channels.isEmpty() || inPip || searchOpen) {
            return;
        }
        M3u.Channel c = channels.get(current);
        long now = System.currentTimeMillis();
        List<Epg.Prog> l = Epg.upcoming(progsOf(c), now, 10);
        LinearLayout box = sheetBox();
        boolean later = !l.isEmpty() && l.get(l.size() - 1).start > now;
        sheetTitle(box, "📅  " + c.name, l.isEmpty() ? null
                : later ? "Tocá un programa que viene y te aviso cuando empiece" : "Lo que está en el aire y lo que sigue");
        View first = null;
        for (int i = 0; i < l.size(); i++) {
            Epg.Prog p = l.get(i);
            boolean isNow = p.start <= now;
            if (i == 0) {
                sectionLabel(box, isNow ? "Ahora" : "Lo próximo");
            } else if (i == 1 && l.get(0).start <= now) {
                sectionLabel(box, "Después");
            }
            View b = progBlock(c, p, isNow);
            addRow(box, b);
            if (first == null) {
                first = b;
            }
        }
        if (l.isEmpty()) {
            TextView t = new TextView(this);
            t.setText(guide.isEmpty() ? "La guía de programación todavía se está cargando (o no hay internet)."
                    : "No hay guía de programación para este canal.");
            t.setTextColor(Color.argb(190, 255, 255, 255));
            t.setTextSize(isTv ? 17 : 14);
            t.setPadding(dp(4), dp(16), dp(4), dp(8));
            box.addView(t);
        }
        sheet(box, false);
        if (isTv && first != null) {
            first.requestFocus();
        }
    }

    /**
     * Un programa en la hoja de programación: horario arriba, título, y la descripción si está en el aire. Los que
     * todavía no empezaron se tocan para que avise cuando arranquen (y otra vez para dejar de avisar).
     */
    private View progBlock(final M3u.Channel c, final Epg.Prog p, boolean isNow) {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(dp(14), dp(isTv ? 14 : 12), dp(14), dp(isTv ? 14 : 12));
        b.setBackground(isTv || !isNow ? pressable(TILE, 14) : round(TILE, 14));
        b.setFocusable(isTv); // en la TV, para poder bajar por la lista con el control
        final TextView time = new TextView(this);
        setProgTime(time, c, p, isNow);
        if (!isNow) {
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    toggleReminder(c, p);
                    setProgTime(time, c, p, false);
                }
            });
        }
        time.setTextSize(isTv ? 14 : 12);
        b.addView(time);
        TextView title = new TextView(this);
        title.setText(p.title);
        title.setTextColor(Color.WHITE);
        title.setTextSize(isTv ? 18 : 15);
        if (isNow) {
            title.setTypeface(Typeface.DEFAULT_BOLD);
        }
        title.setPadding(0, dp(3), 0, 0);
        b.addView(title);
        if (isNow && p.desc.length() > 0) {
            TextView desc = new TextView(this);
            desc.setText(p.desc);
            desc.setTextColor(Color.argb(170, 255, 255, 255));
            desc.setTextSize(isTv ? 15 : 13);
            desc.setPadding(0, dp(6), 0, 0);
            b.addView(desc);
        }
        return b;
    }

    /** La línea del horario: "▶" si está en el aire, "🔔 Te aviso" si está marcado. */
    private void setProgTime(TextView time, M3u.Channel c, Epg.Prog p, boolean isNow) {
        boolean set = !isNow && Reminders.isSet(reminders, Sources.keyOf(c), p.start);
        time.setText((isNow ? "▶  " : "") + hm.format(new java.util.Date(p.start)) + " – "
                + hm.format(new java.util.Date(p.stop)) + (set ? "   🔔 Te aviso" : ""));
        time.setTextColor(isNow || set ? ACCENT : Color.argb(150, 255, 255, 255));
    }

    /** "Avisame cuando empiece": marca o desmarca el programa y deja programada la alarma. */
    private void toggleReminder(M3u.Channel c, Epg.Prog p) {
        String key = Sources.keyOf(c);
        // lo último guardado (si sonó un aviso con la app abierta, ya no está en la lista)
        reminders = Reminders.decode(prefs.getString(ReminderReceiver.PREF, ""));
        if (Reminders.isSet(reminders, key, p.start)) {
            reminders = Reminders.remove(reminders, key, p.start);
            toast("Listo, no te aviso de " + p.title);
        } else {
            if (p.start <= System.currentTimeMillis()) {
                return;
            }
            reminders = Reminders.add(reminders, new Reminders.Reminder(key, c.name, p.title, p.start, p.stop));
            toast("Te aviso cuando empiece " + p.title + " (" + hm.format(new java.util.Date(p.start)) + ")");
            askNotifications();
        }
        prefs.edit().putString(ReminderReceiver.PREF, Reminders.encode(reminders)).apply();
        ReminderReceiver.schedule(this, reminders);
    }

    /** En Android 13 o más hay que pedir permiso para mostrar notificaciones (una sola vez). */
    private void askNotifications() {
        if (Build.VERSION.SDK_INT < 33
                || checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED) {
            return;
        }
        if (!prefs.getBoolean("askedNotifRem", false)) {
            prefs.edit().putBoolean("askedNotifRem", true).apply();
            requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 2);
        } else {
            toast("Para recibir el aviso, activá las notificaciones de TV Canales en Ajustes");
        }
    }

    // ------------------------------------------------------------------ otras fuentes de canales

    private boolean sourceOn(Sources.Source s) {
        return prefs.getBoolean("src_" + s.id, true);
    }

    /**
     * Baja (o lee del disco) las fuentes activadas y las suma al final de la lista principal. Todo en segundo plano:
     * la pantalla sigue con la lista que ya tiene y recién cuando está lista se cambia, sin mover el canal actual.
     */
    private void loadExtras(final boolean force) {
        final int gen = ++extrasGen;
        final List<M3u.Channel> base = baseChannels;
        new Thread(new Runnable() {
            @Override
            public void run() {
                for (int i = 0; i < Sources.ALL.length; i++) {
                    Sources.Source src = Sources.ALL[i];
                    if (!sourceOn(src)) {
                        extraParsed.remove(src.id);
                        continue;
                    }
                    if (gen != extrasGen) {
                        return; // llegó un pedido más nuevo
                    }
                    if (force || !extraParsed.containsKey(src.id)) {
                        List<M3u.Channel> list = fetchSource(src, force);
                        if (list != null) {
                            extraParsed.put(src.id, list);
                            postMerged(gen, base, false); // lo que ya llegó se puede ver sin esperar al resto
                        }
                    }
                }
                postMerged(gen, base, true);
            }
        }).start();
    }

    private List<M3u.Channel> fetchSource(Sources.Source s, boolean force) {
        File f = new File(getFilesDir(), "src_" + s.id + ".dat");
        long age = f.exists() ? System.currentTimeMillis() - f.lastModified() : Long.MAX_VALUE;
        if (!force && age < EXTRA_MAX_AGE_MS) {
            List<M3u.Channel> l = Sources.parse(s, readFile(f));
            if (!l.isEmpty()) {
                srcStatus.put(s.id, l.size() + " canales (guardada: " + age(f) + ")");
                return l;
            }
        }
        String why = "lista vacía";
        try {
            String text = download(s.url);
            List<M3u.Channel> l = Sources.parse(s, text);
            if (!l.isEmpty()) {
                writeFile(f, text);
                srcStatus.put(s.id, l.size() + " canales (recién bajada)");
                log(s.label + ": " + l.size() + " canales");
                return l;
            }
        } catch (Exception e) {
            why = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        }
        log(s.label + ": no se pudo bajar (" + why + ")");
        if (f.exists()) {
            List<M3u.Channel> l = Sources.parse(s, readFile(f));
            if (!l.isEmpty()) {
                srcStatus.put(s.id, l.size() + " canales (copia vieja: " + age(f) + "; no se pudo bajar: " + why + ")");
                return l;
            }
        }
        srcStatus.put(s.id, "no se pudo bajar: " + why);
        return null;
    }

    private void postMerged(final int gen, final List<M3u.Channel> base, final boolean last) {
        List<List<M3u.Channel>> extras = new ArrayList<List<M3u.Channel>>();
        for (int i = 0; i < Sources.ALL.length; i++) {
            List<M3u.Channel> l = extraParsed.get(Sources.ALL[i].id);
            if (l != null && sourceOn(Sources.ALL[i])) {
                extras.add(l);
            }
        }
        final List<M3u.Channel> merged = Sources.unify(Sources.merge(base, extras));
        handler.post(new Runnable() {
            @Override
            public void run() {
                applyMerged(gen, base, merged, last);
            }
        });
    }

    private void applyMerged(int gen, List<M3u.Channel> base, List<M3u.Channel> merged, boolean last) {
        if (gen != extrasGen || base != baseChannels || merged.size() == allChannels.size() && !last) {
            return; // quedó vieja (hubo otra carga) o no cambia nada
        }
        setAll(merged);
        if (waitingResume && resumeKey != null) {
            String key = resumeKey;
            int idx = indexOfKey(channels, key, -1);
            int a = idx >= 0 ? -1 : indexOfKey(allChannels, key, -1);
            if (idx >= 0 || a >= 0 || last) {
                if (idx >= 0) {
                    current = idx;
                } else if (a >= 0) {
                    useTab(Tabs.ALL, allChannels.get(a));
                }
                if (idx < 0 && a < 0 && resumeFromReminder) {
                    showOsd("El canal del aviso ya no está en la lista", false);
                }
                waitingResume = false;
                resumeFromReminder = false;
                handler.removeCallbacks(resumeTimeout);
                maybeStart();
            }
        }
        if (searchOpen) {
            loadGuide(guideTab);
        }
        if (last) {
            log("Canales en total: " + allChannels.size());
            handler.removeCallbacks(epgTask);
            handler.postDelayed(epgTask, 8000); // la guía de programación, cuando ya están todos los canales
        }
        if (last && announceExtras) {
            announceExtras = false;
            toast("Canales en total: " + allChannels.size());
        }
    }

    private void openSources() {
        final Sources.Source[] all = Sources.ALL;
        final boolean[] changed = {false};
        LinearLayout box = sheetBox();
        sheetTitle(box, "➕  Fuentes de canales", "Se suman a la lista principal (iptv-org en español). Los repetidos se unifican.");
        sectionLabel(box, "Listas");
        String[] icons = {"🇦🇷", "🍿", "✅", "🇵🇹", "🌎", "🗺️"};
        View first = null;
        for (int i = 0; i < all.length; i++) {
            final Sources.Source src = all[i];
            List<M3u.Channel> l = extraParsed.get(src.id);
            String st = srcStatus.get(src.id);
            String detail = l != null ? l.size() + " canales" : st != null && sourceOn(src) ? st : sourceOn(src) ? "cargando…" : "apagada";
            final android.widget.Switch sw = makeSwitch();
            sw.setChecked(sourceOn(src));
            View r = row(i < icons.length ? icons[i] : "📺", src.name, detail, sw, new Runnable() {
                @Override
                public void run() {
                    prefs.edit().putBoolean("src_" + src.id, sw.isChecked()).apply();
                    changed[0] = true;
                }
            });
            if (first == null) {
                first = r;
            }
            addRow(box, r);
        }
        sheet(box, false, new Runnable() {
            @Override
            public void run() {
                if (changed[0]) {
                    toast("Cargando canales…");
                    announceExtras = true;
                    loadExtras(false);
                }
            }
        });
        if (isTv && first != null) {
            first.requestFocus();
        }
    }

    private static String readFile(File f) {
        try {
            if (!f.exists()) {
                return "";
            }
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            in.close();
            return out.toString("UTF-8");
        } catch (IOException e) {
            return "";
        }
    }

    private static void writeFile(File f, String text) {
        try {
            File tmp = new File(f.getPath() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            out.write(text.getBytes("UTF-8"));
            out.close();
            if (!tmp.renameTo(f)) {
                tmp.delete();
            }
        } catch (IOException ignored) {
        }
    }

    private void writeCache(String text) {
        try {
            FileOutputStream out = new FileOutputStream(cacheFile());
            out.write(text.getBytes("UTF-8"));
            out.close();
        } catch (IOException ignored) {
        }
    }

    private String readCache() {
        try {
            File f = cacheFile();
            if (!f.exists()) {
                return "";
            }
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            in.close();
            return out.toString("UTF-8");
        } catch (IOException e) {
            return "";
        }
    }

    // ------------------------------------------------------------------ cambio de canal

    /** Empieza a ver el canal [index] (con vuelta al principio / final). Verifica antes de reproducir. */
    private void go(int index) {
        int n = channels.size();
        if (n == 0 || !surfaceReady) {
            started = false;
            return;
        }
        started = true;
        current = ((index % n) + n) % n;
        final int my = ++token;
        openInYoutube = null;
        stopTimeshift();
        cancelTimers();
        stopPlayback();
        rendered = false;
        triedOriginal = false;
        reconnects = 0;
        curPlayUrl = null;

        final M3u.Channel c = channels.get(current);

        if (!isOnline()) {
            setLoading(false);
            statusRetry = true;
            showOsd(null, false);
            showStatus("Sin conexión a internet.\n" + tapOrOk() + " para reintentar.");
            return;
        }

        hideStatus();
        handler.removeCallbacks(preloadTask);
        if (!casting && pre != null && preFor == c) { // el siguiente ya estaba precargado: cambio instantáneo
            adoptPreloaded(my, c);
            prefetch();
            return;
        }
        releasePre();
        setLoading(true);
        showOsd(skipChain > 0 ? "Buscando un canal que ande…" : "Conectando…", true);
        tryVariant(my, c, 0);
        prefetch();
    }

    /** Prueba las direcciones del canal desde [from]: la primera que ande se reproduce; si ninguna, el siguiente canal. */
    private void tryVariant(final int my, final M3u.Channel c, int from) {
        if (my != token) {
            return;
        }
        final List<M3u.Channel> vs = variants(c);
        for (int i = from; i < vs.size(); i++) {
            final M3u.Channel v = vs.get(i);
            int st = probe.state(v.url);
            if (st == StreamProbe.DEAD) {
                if (!Streaming.isLivePage(v.url)) {
                    continue;
                }
                probe.forget(v.url); // streaming: pudo haber arrancado hace un minuto, se vuelve a mirar
                st = StreamProbe.UNKNOWN;
            }
            playing = v;
            playingFor = c;
            variantIdx = i;
            if (i > 0) {
                showOsd("Probando otra señal del canal (" + (i + 1) + "/" + vs.size() + ")…", true);
            }
            if (st == StreamProbe.ALIVE) {
                String resolved = probe.playUrl(v.url);
                startPlayer(my, resolved != null ? resolved : v.url);
                return;
            }
            final int idx = i;
            probe.check(v.url, v.headers, true, new StreamProbe.Callback() {
                @Override
                public void done(final StreamProbe.Result r) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (my != token) {
                                return; // el usuario ya cambió de canal
                            }
                            if (r.alive) {
                                startPlayer(my, r.playUrl != null ? r.playUrl : v.url);
                            } else {
                                if (Streaming.liveOnly(c)) {
                                    log("Streaming " + c.name + " (" + v.url + "): " + r.reason);
                                    if (!StreamProbe.NOT_LIVE.equals(r.reason)) {
                                        streamFailReason = r.reason;
                                    }
                                }
                                tryVariant(my, c, idx + 1);
                            }
                        }
                    });
                }
            });
            return;
        }
        noMoreSignals(my, c);
    }

    /** Por qué falló el último canal de streaming (null: simplemente no estaba en vivo). */
    private String streamFailReason;
    /** Si no se pudo abrir un vivo de YouTube: el enlace para verlo en la app de YouTube con el próximo toque. */
    private String openInYoutube;

    /** Enlace al vivo en YouTube: el video exacto si se sabe (lo abre también la app de la tele), si no la página /live. */
    private String youtubeLink(M3u.Channel c, String why) {
        String page = null;
        for (M3u.Channel v : variants(c)) {
            if (Streaming.kindOf(v.url) == Streaming.YOUTUBE) {
                page = v.url;
                break;
            }
        }
        if (page == null) {
            return null;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("video ([A-Za-z0-9_-]{11})").matcher(why);
        return m.find() ? "https://www.youtube.com/watch?v=" + m.group(1) : page;
    }

    /**
     * Se probaron todas las señales del canal. Uno de streaming que no está en vivo se queda en pantalla con un aviso (no
     * se salta a otro canal: se eligió ese a propósito); cualquier otro pasa al siguiente, como siempre.
     */
    private void noMoreSignals(int my, M3u.Channel c) {
        if (my != token) {
            return;
        }
        if (!Streaming.liveOnly(c)) {
            skipNext(my);
            return;
        }
        String why = streamFailReason;
        streamFailReason = null;
        stopPlayback();
        setLoading(false);
        handler.removeCallbacks(hideOsd);
        osdCard.setVisibility(View.GONE); // que el cartel del canal no tape el aviso ni se coma el toque
        statusRetry = true;
        if (why == null) {
            openInYoutube = null;
            showStatus("📴  " + c.name + " no está en vivo ahora.\n"
                    + (Streaming.isStreaming(c) ? "Los canales de streaming transmiten en horarios fijos.\n"
                            : "Su vivo de YouTube está cortado en este momento.\n")
                    + tapOrOk() + " para volver a mirar.");
        } else {
            log("Streaming " + c.name + " sin abrir: " + why);
            openInYoutube = youtubeLink(c, why);
            if (openInYoutube != null) {
                showStatus("No pude abrir el vivo de " + c.name + " dentro de la app\n(YouTube lo está bloqueando).\n\n"
                        + tapOrOk() + " para verlo en la app de YouTube.");
            } else {
                showStatus("No pude abrir el vivo de " + c.name + ".\n" + tapOrOk() + " para reintentar.");
            }
        }
        if (searchOpen) {
            adapter.notifyDataSetChanged();
        }
    }

    private final Runnable updateTask = new Runnable() {
        @Override
        public void run() {
            if (Update.due(System.currentTimeMillis(), prefs.getLong("upd_checked", 0))) {
                checkUpdate(false);
            }
        }
    };

    private int myVersionCode() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return Integer.MAX_VALUE; // si no se sabe, mejor no ofrecer nada
        }
    }

    private String myVersionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    /** Lee apk/version.json en segundo plano (pesa unos bytes, así que se lee también con datos móviles). */
    private void checkUpdate(final boolean manual) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                if (pendingInstall == null) { // lo que haya quedado de una actualización anterior ya no sirve
                    ApkProvider.file(MainActivity.this).delete();
                }
                Update.Info info = null;
                String sha = null;
                try { // último commit: así no se lee una copia vieja del version.json
                    sha = Update.parseSha(download(Update.LATEST_COMMIT_URL, Update.ACCEPT_SHA));
                } catch (Exception e) {
                    log("Actualización: no se pudo ver el último commit (" + e.getMessage() + "), se usa la rama");
                }
                try {
                    info = Update.parse(download(Update.jsonUrl(sha), null), sha);
                } catch (Exception e) {
                    log("Actualización: no se pudo leer version.json (" + e.getMessage() + ")");
                }
                final Update.Info found = info;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        onUpdateInfo(found, manual);
                    }
                });
            }
        }).start();
    }

    private void onUpdateInfo(Update.Info info, boolean manual) {
        if (info == null) {
            if (manual) {
                toast("No pude ver si hay versión nueva. Probá más tarde");
            }
            return;
        }
        int mine = myVersionCode();
        if (!Update.isNewer(info, mine)) {
            prefs.edit().putLong("upd_checked", System.currentTimeMillis()).apply();
            if (manual) {
                toast("Tenés la última versión (" + myVersionName() + ")");
            }
            return;
        }
        log("Actualización: hay versión " + info.name + " (" + info.code + ")");
        if (!manual) {
            if (!Update.shouldAnnounce(info, mine, prefs.getInt("upd_announced", 0))) {
                prefs.edit().putLong("upd_checked", System.currentTimeMillis()).apply();
                return; // de esta versión ya avisé: queda en Ajustes → Buscar actualización
            }
            if (!resumed || inPip || searchOpen || menuOpen) {
                return; // no se interrumpe: avisa la próxima vez que se abra la app
            }
        }
        prefs.edit().putLong("upd_checked", System.currentTimeMillis()).putInt("upd_announced", info.code).apply();
        showUpdateSheet(info);
    }

    private void showUpdateSheet(final Update.Info info) {
        final android.app.Dialog[] d = new android.app.Dialog[1];
        LinearLayout box = sheetBox();
        sheetTitle(box, "⬇️  Hay una versión nueva", "TV Canales " + info.name + " · tenés la " + myVersionName());
        boolean meter = metered();
        sectionLabel(box, meter ? "Estás con datos móviles (pesa menos de 200 KB)" : "¿La instalo?");
        // los botones van primero: así se ven siempre, aunque las novedades sean largas
        View install = row("⬇️", meter ? "Bajar igual e instalar" : "Actualizar a la " + info.name,
                "Se baja y se abre el instalador de Android", null, new Runnable() {
                    @Override
                    public void run() {
                        d[0].dismiss();
                        downloadUpdate(info);
                    }
                });
        addRow(box, install);
        View later = row("🕐", "Ahora no", "Queda en Ajustes → Buscar actualización", null, new Runnable() {
            @Override
            public void run() {
                d[0].dismiss();
            }
        });
        addRow(box, later);
        if (info.notes.length() > 0) {
            sectionLabel(box, "Novedades");
            TextView t = new TextView(this);
            t.setText(info.notes);
            t.setTextColor(Color.argb(215, 255, 255, 255));
            t.setTextSize(isTv ? 17 : 14);
            t.setPadding(dp(4), 0, dp(4), dp(8));
            box.addView(t);
        }
        d[0] = sheet(box, false);
        if (isTv) {
            (meter ? later : install).requestFocus();
        }
    }

    /** Dónde se guarda el APK: el instalador lo lee por ApkProvider (Android 7+) o como archivo (Android 5 y 6). */
    private java.io.File updateFile() {
        if (Build.VERSION.SDK_INT >= 24) {
            return ApkProvider.file(this);
        }
        java.io.File ext = getExternalCacheDir();
        return new java.io.File(ext != null ? ext : getCacheDir(), "tvcanales.apk");
    }

    private void downloadUpdate(final Update.Info info) {
        toast("Bajando la versión " + info.name + "…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                java.io.File f = updateFile();
                java.io.File dir = f.getParentFile();
                if (dir != null) {
                    dir.mkdirs();
                }
                String err = downloadToFile(info.apkUrl(), f);
                String problem = err;
                if (err == null) {
                    android.content.pm.PackageInfo pi = getPackageManager().getPackageArchiveInfo(f.getPath(), 0);
                    if (pi == null || !Update.apkMatches(pi.packageName, pi.versionCode, info)) {
                        problem = "el APK no es la versión " + info.name;
                        f.delete();
                    }
                }
                final String why = problem;
                log("Actualización: " + (why == null ? "APK " + info.name + " bajado" : "falló la descarga (" + why + ")"));
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (why != null) {
                            toast(why.startsWith("el APK") ? "Lo que hay en GitHub todavía no es la " + info.name + ". Probá más tarde"
                                    : "No se pudo bajar la actualización. Probá más tarde");
                            return;
                        }
                        if (canInstall()) {
                            launchInstaller(info);
                        } else {
                            askInstallPermission(info);
                        }
                    }
                });
            }
        }).start();
    }

    /** Desde Android 8 el usuario le tiene que dar permiso a la app (una sola vez) para instalar actualizaciones. */
    private boolean canInstall() {
        if (Build.VERSION.SDK_INT < 26) {
            return true;
        }
        try {
            Object r = PackageManager.class.getMethod("canRequestPackageInstalls").invoke(getPackageManager());
            return Boolean.TRUE.equals(r);
        } catch (Exception e) {
            return true; // si no se puede saber, se prueba directo: Android pide el permiso él mismo
        }
    }

    private void askInstallPermission(final Update.Info info) {
        final android.app.Dialog[] d = new android.app.Dialog[1];
        LinearLayout box = sheetBox();
        sheetTitle(box, "🔐  Falta un permiso", "Android pide permiso una sola vez para que TV Canales instale sus "
                + "actualizaciones. Activá «Permitir de esta fuente» y volvé: la instalación sigue sola");
        List<View> tiles = new ArrayList<View>();
        tiles.add(tile("⚙️", "Dar permiso", true, new Runnable() {
            @Override
            public void run() {
                d[0].dismiss();
                pendingInstall = info;
                try {
                    startActivity(new Intent("android.settings.MANAGE_UNKNOWN_APP_SOURCES",
                            Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    pendingInstall = null;
                    launchInstaller(info); // sin esa pantalla, el instalador pide el permiso él mismo
                }
            }
        }));
        tiles.add(tile("🕐", "Ahora no", true, new Runnable() {
            @Override
            public void run() {
                d[0].dismiss();
            }
        }));
        tileGrid(box, tiles);
        d[0] = sheet(box, false);
        if (isTv) {
            tiles.get(0).requestFocus();
        }
    }

    private void launchInstaller(Update.Info info) {
        java.io.File f = updateFile();
        if (!f.isFile()) {
            toast("La actualización se borró. Buscala de nuevo en Ajustes");
            return;
        }
        Uri uri;
        if (Build.VERSION.SDK_INT >= 24) {
            uri = ApkProvider.uri();
        } else {
            f.setReadable(true, false); // el instalador es otra app y lo tiene que poder leer
            uri = Uri.fromFile(f);
        }
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri, "application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            log("Actualización: abriendo el instalador para la " + info.name);
            startActivity(i);
        } catch (Exception e) {
            log("Actualización: no hay instalador (" + e.getClass().getSimpleName() + ")");
            toast("Este equipo no deja instalar desde la app. Bajá la " + info.name + " desde GitHub");
        }
    }

    // ------------------------------------------------------------------ precarga del canal siguiente

    private boolean metered() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            return cm != null && cm.isActiveNetworkMetered();
        } catch (Exception e) {
            return true;
        }
    }

    private boolean preloadOn() {
        return prefs.getBoolean(Preload.PREF, Preload.DEFAULT_ON);
    }

    private void schedulePreload() {
        handler.removeCallbacks(preloadTask);
        preTries = 0;
        handler.postDelayed(preloadTask, PRELOAD_DELAY_MS);
    }

    /** Prepara (sin mostrar) el canal al que probablemente se pase después, en la dirección en que se viene cambiando. */
    private void startPreload() {
        if (!Preload.allowed(preloadOn(), metered(), casting, inPip, resumed, rendered, channels.size())) {
            return; // apagada en Ajustes, o con datos móviles no se gasta de más
        }
        M3u.Channel target = channels.get(Preload.target(current, direction, channels.size()));
        if (pre != null && preFor == target) {
            return;
        }
        releasePre();
        M3u.Channel v = null;
        String url = null;
        for (M3u.Channel cand : variants(target)) {
            int st = probe.state(cand.url);
            if (st == StreamProbe.DEAD) {
                continue;
            }
            if (st == StreamProbe.ALIVE) {
                v = cand;
                String r = probe.playUrl(cand.url);
                url = r != null ? r : cand.url;
            }
            break;
        }
        if (url == null) { // todavía no se sabe si anda: se espera la verificación que ya está en curso
            if (++preTries <= 4) {
                handler.postDelayed(preloadTask, 3000);
            }
            return;
        }
        try {
            MediaPlayer m = createPlayer();
            pre = m;
            preFor = target;
            preVariant = v;
            preUrl = url;
            preReady = false;
            preW = 0;
            preH = 0;
            if (v.headers.isEmpty()) {
                m.setDataSource(this, Uri.parse(url));
            } else {
                m.setDataSource(this, Uri.parse(url), v.headers);
            }
            m.prepareAsync();
            handler.postDelayed(preloadExpire, PRELOAD_MAX_AGE_MS);
        } catch (Exception e) {
            releasePre();
        }
    }

    private void releasePre() {
        handler.removeCallbacks(preloadExpire);
        if (pre != null) {
            try {
                pre.release();
            } catch (Exception ignored) {
            }
            pre = null;
        }
        preFor = null;
        preVariant = null;
        preReady = false;
    }

    /** Usa el reproductor precargado como el principal. */
    private void adoptPreloaded(int my, M3u.Channel c) {
        log("Cambio instantáneo (precargado): " + c.name);
        MediaPlayer m = pre;
        boolean ready = preReady;
        handler.removeCallbacks(preloadExpire);
        playing = preVariant;
        playingFor = c;
        variantIdx = Math.max(0, variants(c).indexOf(preVariant));
        curPlayUrl = preUrl;
        int w = preW;
        int h = preH;
        pre = null;
        preFor = null;
        preVariant = null;
        preReady = false;
        if (mp != null) {
            try {
                mp.release();
            } catch (Exception ignored) {
            }
        }
        mp = m;
        setLoading(!ready);
        showOsd(null, !ready);
        try {
            mp.setDisplay(surface.getHolder());
            if (w > 0 && h > 0) {
                videoW = w;
                videoH = h;
                surface.setVideoSize(w, h);
            }
            if (ready) {
                mp.start();
                handler.postDelayed(renderTimeoutTask, RENDER_TIMEOUT_MS);
            } else {
                handler.postDelayed(prepareTimeoutTask, PREPARE_TIMEOUT_MS);
            }
        } catch (Exception e) {
            releasePlayer();
            setLoading(true);
            tryVariant(my, c, 0);
        }
    }

    /** El canal actual no sirve: pasa al siguiente en la misma dirección en que venía el usuario. */
    private void skipNext(final int my) {
        if (my != token) {
            return;
        }
        skipChain++;
        if (skipChain >= MAX_SKIPS) {
            stopPlayback();
            setLoading(false);
            statusRetry = true;
            showStatus("Varios canales seguidos sin señal.\n"
                    + (isTv ? "Cambiá de canal o apretá OK" : "Deslizá o tocá") + " para seguir probando.");
            return;
        }
        if (probe.looksOffline()) {
            setLoading(false);
            statusRetry = true;
            showStatus("Parece que no hay conexión a internet.\n" + tapOrOk() + " para reintentar.");
            return;
        }
        showOsd("Sin señal, probando el siguiente…", true);
        handler.post(new Runnable() {
            @Override
            public void run() {
                if (my == token) {
                    go(current + direction);
                }
            }
        });
    }

    private void prefetch() {
        if (probe.looksOffline()) {
            return;
        }
        int n = channels.size();
        boolean meter = metered();
        for (int k = 1; k <= PREFETCH_AHEAD; k++) {
            M3u.Channel c = channels.get((((current + direction * k) % n) + n) % n);
            if (!meter || !Streaming.isLivePage(c.url)) { // con datos móviles no se baja la página de YouTube de adelanto
                probe.check(c.url, c.headers, false, null);
            }
        }
        for (int k = 1; k <= PREFETCH_BEHIND; k++) {
            M3u.Channel c = channels.get((((current - direction * k) % n) + n) % n);
            if (!meter || !Streaming.isLivePage(c.url)) {
                probe.check(c.url, c.headers, false, null);
            }
        }
    }

    // ------------------------------------------------------------------ reproductor

    private void ensurePlayer() {
        if (mp == null) {
            mp = createPlayer();
        }
    }

    /** Un reproductor con todos los avisos conectados (sirve para el principal y para el precargado). */
    private MediaPlayer createPlayer() {
        final MediaPlayer p = new MediaPlayer();
        p.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build());
        p.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            @Override
            public void onPrepared(MediaPlayer m) {
                if (m == pre) {
                    preReady = true;
                    return;
                }
                if (m != MainActivity.this.mp) {
                    return;
                }
                handler.removeCallbacks(prepareTimeoutTask);
                try {
                    m.start();
                } catch (Exception e) {
                    onPlayerFailure();
                    return;
                }
                handler.postDelayed(renderTimeoutTask, RENDER_TIMEOUT_MS);
            }
        });
        p.setOnInfoListener(new MediaPlayer.OnInfoListener() {
            @Override
            public boolean onInfo(MediaPlayer m, int what, int extra) {
                if (m != MainActivity.this.mp) {
                    return true;
                }
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    if (tsSwitching) {
                        tsSwitching = false;
                        handler.removeCallbacks(prepareTimeoutTask);
                        handler.removeCallbacks(renderTimeoutTask);
                        setLoading(false);
                        if (tsDelayed) {
                            tsRenderedAt = SystemClock.uptimeMillis();
                        }
                        tsUpdateBar();
                    }
                    onRendered();
                } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) {
                    bufferStartPos = playbackPosition();
                    if (rendered) {
                        setLoading(true);
                    }
                    handler.removeCallbacks(bufferTimeoutTask);
                    handler.postDelayed(bufferTimeoutTask, BUFFER_TIMEOUT_MS);
                } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) {
                    handler.removeCallbacks(bufferTimeoutTask);
                    if (rendered) {
                        setLoading(false);
                    }
                }
                return true;
            }
        });
        p.setOnVideoSizeChangedListener(new MediaPlayer.OnVideoSizeChangedListener() {
            @Override
            public void onVideoSizeChanged(MediaPlayer m, int width, int height) {
                if (m == pre) {
                    preW = width;
                    preH = height;
                    return;
                }
                if (m != MainActivity.this.mp) {
                    return;
                }
                videoW = width;
                videoH = height;
                surface.setVideoSize(width, height);
            }
        });
        p.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override
            public boolean onError(MediaPlayer m, int what, int extra) {
                if (m == pre) {
                    final MediaPlayer bad = m;
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (pre == bad) { // si ya se adoptó como principal, lo maneja onPlayerFailure
                                releasePre();
                            }
                        }
                    });
                } else if (m == MainActivity.this.mp) {
                    lastPlayerError = "código " + what + "/" + extra;
                    onPlayerFailure();
                }
                return true;
            }
        });
        p.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
            @Override
            public void onCompletion(MediaPlayer m) {
                // En vivo no debería terminar nunca: se trata como un corte.
                if (m == MainActivity.this.mp) {
                    onPlayerFailure();
                }
            }
        });
        return p;
    }

    private void startPlayer(int my, String playUrl) {
        if (my != token) {
            return;
        }
        if (casting) {
            castChannel(my);
            return;
        }
        if (!surfaceReady) {
            return;
        }
        curPlayUrl = playUrl;
        M3u.Channel c = playing != null && playingFor == channels.get(current) ? playing : channels.get(current);
        try {
            ensurePlayer();
            mp.reset();
            mp.setDisplay(surface.getHolder());
            if (c.headers.isEmpty()) {
                mp.setDataSource(this, Uri.parse(playUrl));
            } else {
                mp.setDataSource(this, Uri.parse(playUrl), c.headers);
            }
            mp.prepareAsync();
        } catch (Exception e) {
            releasePlayer(); // se vuelve a crear en el próximo intento
            onPlayerFailure();
            return;
        }
        handler.removeCallbacks(prepareTimeoutTask);
        handler.postDelayed(prepareTimeoutTask, PREPARE_TIMEOUT_MS);
    }

    /** Llegó la primera imagen: el canal funciona. */
    private void onRendered() {
        if (rendered) {
            return;
        }
        rendered = true;
        reconnects = 0;
        skipChain = 0;
        playerFailStreak = 0;
        handler.removeCallbacks(prepareTimeoutTask);
        handler.removeCallbacks(renderTimeoutTask);
        setLoading(false);
        hideStatus();
        statusRetry = false;
        if (current < channels.size()) {
            M3u.Channel ch = channels.get(current);
            M3u.Channel c = playing != null && playingFor == ch ? playing : ch;
            probe.markAlive(c.url, curPlayUrl != null ? curPlayUrl : c.url);
            addRecent(ch);
            String k = Sources.keyOf(ch);
            if (!k.equals(lastRenderedKey)) {
                if (lastRenderedKey != null) {
                    prevKey = lastRenderedKey;
                }
                lastRenderedKey = k;
            }
        }
        schedulePreload();
        if (!metered()) {
            startTimeshiftIfPossible(); // en wifi se va guardando de entrada (con datos, recién al pausar)
        }
        String hint = null;
        if (!hintShown && !isTv) {
            hintShown = true;
            hint = "Deslizá ← → para cambiar de canal  ·  Lupa: guía con pestañas  ·  Menú: arriba a la izquierda";
        }
        showOsd(hint, false);
    }

    /** El reproductor falló o se cortó: reintenta con cuidado y, si no hay caso, salta al siguiente. */
    private void onPlayerFailure() {
        if (tsDelayed) {
            cancelTimers();
            log("Volver atrás falló en " + (channels.isEmpty() ? "?" : channels.get(current).name) + ": " + lastPlayerError);
            String live = tsLiveUrl;
            stopTimeshift();
            toast("No pude seguir mirando atrás: vuelvo al vivo");
            if (live != null) {
                tsSwitching = true;
                setLoading(true);
                startPlayer(token, live);
                return;
            }
        }
        tsSwitching = false;
        cancelTimers();
        if (channels.isEmpty()) {
            return;
        }
        final int my = token;
        boolean wasRendered = rendered;
        rendered = false;
        if (!wasRendered) {
            playerFailStreak++;
        }
        stopPlayback();
        final M3u.Channel ch = channels.get(current);
        M3u.Channel c = playing != null && playingFor == ch ? playing : ch;

        if (wasRendered && reconnects < 2) {
            // Estaba andando y se cortó: reconectar al mismo canal
            reconnects++;
            setLoading(true);
            showOsd("Reconectando…", true);
            startPlayer(my, curPlayUrl != null ? curPlayUrl : c.url);
            return;
        }
        if (!wasRendered && !triedOriginal && curPlayUrl != null && !curPlayUrl.equals(c.url)) {
            triedOriginal = true;
            if (Streaming.isLivePage(c.url)) {
                // Canal de streaming: la página no se reproduce, pero la lista HLS pudo vencer: se averigua de nuevo
                probe.forget(c.url);
                setLoading(true);
                tryVariant(my, ch, playingFor == ch ? variantIdx : 0);
                return;
            }
            // Falló la variante elegida: probar con la URL original del canal
            startPlayer(my, c.url);
            return;
        }
        log("No anduvo: " + ch.name + (lastPlayerError.length() > 0 ? " (" + lastPlayerError + ")" : ""));
        if (playerFailStreak <= MAX_PLAYER_FAILS_TO_BLAME_CHANNEL) {
            probe.markDead(c.url); // si fallan muchos seguidos, es más probable que sea el equipo: no ensuciar la memoria
        }
        int from = playingFor == ch ? variantIdx + 1 : 1;
        if (from < variants(ch).size()) {
            setLoading(true);
            triedOriginal = false;
            reconnects = 0;
            tryVariant(my, ch, from); // otra señal del mismo canal antes de pasar al siguiente
        } else {
            if (Streaming.liveOnly(ch)) {
                streamFailReason = "el reproductor no pudo abrir la transmisión";
            }
            noMoreSignals(my, ch);
        }
    }

    private int playbackPosition() {
        try {
            return mp == null ? 0 : mp.getCurrentPosition();
        } catch (Exception e) {
            return 0;
        }
    }

    private void stopPlayback() {
        if (mp != null) {
            try {
                mp.reset();
            } catch (Exception e) {
                releasePlayer();
            }
        }
    }

    private void releasePlayer() {
        cancelTimers();
        handler.removeCallbacks(preloadTask);
        releasePre();
        if (mp != null) {
            try {
                mp.release();
            } catch (Exception ignored) {
            }
            mp = null;
        }
    }

    private void cancelTimers() {
        handler.removeCallbacks(castLoadTimeoutTask);
        handler.removeCallbacks(prepareTimeoutTask);
        handler.removeCallbacks(renderTimeoutTask);
        handler.removeCallbacks(bufferTimeoutTask);
    }

    private boolean isOnline() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm == null ? null : cm.getActiveNetworkInfo();
            return ni != null && ni.isConnected();
        } catch (Exception e) {
            return true; // si no se puede saber, se intenta igual
        }
    }

    // ------------------------------------------------------------------ búsqueda

    private LinearLayout buildSearchPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(Color.parseColor("#F513161C"));
        panel.setClickable(true); // que los toques no pasen al video de atrás
        panel.setVisibility(View.GONE);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(14), dp(8), dp(4), dp(8));

        searchBox = new EditText(this);
        searchBox.setHint("Buscar canal…");
        searchBox.setHintTextColor(Color.argb(140, 255, 255, 255));
        searchBox.setTextColor(Color.WHITE);
        searchBox.setTextSize(18);
        searchBox.setBackground(round(TILE, 22)); // oscuro y redondeado, como el resto (antes quedaba blanco)
        searchBox.setPadding(dp(18), dp(10), dp(18), dp(10));
        searchBox.setSingleLine(true);
        searchBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        searchBox.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchBox.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                hideKeyboard();
                return true;
            }
        });
        searchBox.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                filter(s.toString());
            }
        });
        bar.addView(searchBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView close = new TextView(this);
        close.setText("✕");
        close.setTextColor(Color.WHITE);
        close.setTextSize(22);
        close.setPadding(dp(16), dp(8), dp(16), dp(8));
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeSearch();
            }
        });
        bar.addView(close);
        panel.addView(bar);

        // pestañas
        tabsScroll = new HorizontalScrollView(this);
        tabsScroll.setHorizontalScrollBarEnabled(false);
        tabsRow = new LinearLayout(this);
        tabsRow.setOrientation(LinearLayout.HORIZONTAL);
        tabsRow.setPadding(dp(10), 0, dp(10), dp(6));
        tabViews = new TextView[Tabs.NAMES.length];
        tabOrder = Tabs.parseOrder(prefs.getString("tabOrder", null));
        for (int o = 0; o < tabOrder.length; o++) {
            final int tab = tabOrder[o];
            final int i = tab;
            TextView t = new TextView(this);
            t.setText(Tabs.ICONS[i] + "  " + Tabs.NAMES[i]);
            t.setTextSize(isTv ? 20 : 16);
            t.setPadding(dp(14), dp(9), dp(14), dp(9));
            t.setClickable(true);
            t.setFocusable(true);
            t.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    loadGuide(tab);
                }
            });
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.rightMargin = dp(6);
            tabsRow.addView(t, tlp);
            tabViews[i] = t;
            holdToDrag(t, new Runnable() {
                @Override
                public void run() {
                    startTabDrag(tab);
                }
            });
        }
        tabsScroll.addView(tabsRow);
        tabsScroll.setOnDragListener(new View.OnDragListener() {
            @Override
            public boolean onDrag(View v, DragEvent ev) {
                return onTabDrag(ev);
            }
        });
        panel.addView(tabsScroll);

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(dp(14), 0, dp(14), dp(8));
        countryChip = makeChip(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickCountry();
            }
        });
        categoryChip = makeChip(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickCategory();
            }
        });
        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        chipLp.rightMargin = dp(8);
        chips.addView(countryChip, chipLp);
        chips.addView(categoryChip, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        panel.addView(chips);
        updateChips();

        adapter = new GuideAdapter();
        FrameLayout gridBox = new FrameLayout(this);
        grid = new GridView(this);
        grid.setAdapter(adapter);
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setColumnWidth(dp(isTv ? 150 : 104));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(dp(8));
        grid.setVerticalSpacing(dp(8));
        grid.setPadding(dp(10), dp(4), dp(10), dp(10));
        grid.setClipToPadding(false);
        if (isTv) { // con el control: un marco blanco grueso, que se vea de lejos dónde está parado
            android.graphics.drawable.GradientDrawable frame = round(Color.argb(70, 70, 150, 255), 12);
            frame.setStroke(dp(3), Color.WHITE);
            grid.setSelector(frame);
        } else {
            grid.setSelector(new ColorDrawable(Color.argb(120, 70, 150, 255)));
        }
        grid.setDrawSelectorOnTop(true);
        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                playFromGuide(adapter.items.get(position));
            }
        });
        grid.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                if (guideTab == Tabs.FAVORITES) {
                    return true; // en Favoritos, mantener apretado (1 s) es para acomodar: ver holdToDragGrid
                }
                toggleFavorite(adapter.items.get(position));
                adapter.notifyDataSetChanged();
                return true;
            }
        });
        holdToDragGrid();
        grid.setOnDragListener(new View.OnDragListener() {
            @Override
            public boolean onDrag(View v, DragEvent ev) {
                return onFavDrag(ev);
            }
        });
        gridBox.addView(grid, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        guideEmpty = new TextView(this);
        guideEmpty.setTextColor(Color.argb(170, 255, 255, 255));
        guideEmpty.setTextSize(isTv ? 20 : 16);
        guideEmpty.setGravity(Gravity.CENTER);
        guideEmpty.setPadding(dp(30), 0, dp(30), 0);
        guideEmpty.setVisibility(View.GONE);
        gridBox.addView(guideEmpty, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        trashZone = new TextView(this);
        trashZone.setText("🗑  Soltalo acá para quitarlo de favoritos");
        trashZone.setTextColor(Color.WHITE);
        trashZone.setTextSize(isTv ? 18 : 15);
        trashZone.setGravity(Gravity.CENTER);
        trashZone.setPadding(dp(12), dp(16), dp(12), dp(16));
        trashZone.setBackground(round(Color.argb(235, 70, 40, 44), 16));
        trashZone.setVisibility(View.GONE);
        trashZone.setOnDragListener(new View.OnDragListener() {
            @Override
            public boolean onDrag(View v, DragEvent ev) {
                return onTrashDrag(ev);
            }
        });
        FrameLayout.LayoutParams trashLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        trashLp.setMargins(dp(10), dp(2), dp(10), 0);
        gridBox.addView(trashZone, trashLp);
        panel.addView(gridBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        if (isTv) { // qué hace cada tecla de colores sobre el canal marcado
            TextView keys = new TextView(this);
            keys.setText(TvKeys.LEGEND_GUIDE);
            keys.setTextColor(Color.argb(190, 255, 255, 255));
            keys.setTextSize(15);
            keys.setGravity(Gravity.CENTER);
            keys.setPadding(dp(10), dp(6), dp(10), dp(10));
            panel.addView(keys);
        }
        return panel;
    }

    // ------------------------------------------------------------------ pausar y volver atrás en vivo

    /** Lo grabado del canal actual (null: nada). */
    private Timeshift ts;
    /** La señal original, para volver al vivo. */
    private String tsLiveUrl;
    /** Mirando atrás (por el servidor del propio equipo). */
    private boolean tsDelayed;
    private boolean tsPaused;
    /** Segundo de la grabación donde se pausó (NaN: se pausó antes de tener nada grabado). */
    private double tsPausedAt;
    /** Cuándo empezó a verse la sesión con retraso (0: todavía no). */
    private long tsRenderedAt;
    /** Segundo de la grabación donde arranca la sesión con retraso. */
    private double tsSessionStart;
    /** Cambiando entre vivo y atrás: el "cargando" se saca con la primera imagen. */
    private boolean tsSwitching;
    private int tsPendingJump;
    private LinearLayout tsBar;
    private TextView tsPlayBtn;
    private TextView tsLabel;
    private TextView tsLiveBtn;

    /** true si el canal que se está mirando se puede grabar (una lista HLS, sin transmitir a otra pantalla). */
    private boolean timeshiftPossible() {
        return !casting && rendered && curPlayUrl != null
                && curPlayUrl.toLowerCase(java.util.Locale.ROOT).contains(".m3u8");
    }

    private void startTimeshiftIfPossible() {
        if (ts != null || !timeshiftPossible() || channels.isEmpty()) {
            return;
        }
        M3u.Channel ch = channels.get(current);
        M3u.Channel c = playing != null && playingFor == ch ? playing : ch;
        File dir = new File(getCacheDir(), "atras");
        long free = dir.getParentFile() != null ? dir.getParentFile().getUsableSpace() : 0;
        long maxBytes = Math.max(30L * 1024 * 1024, Math.min(400L * 1024 * 1024, free / 4));
        ts = new Timeshift(dir, c.headers, maxBytes, isTv ? 4000000L : 2500000L);
        tsLiveUrl = curPlayUrl;
        ts.start(curPlayUrl);
    }

    /** Deja de grabar y borra lo grabado (al cambiar de canal o salir). */
    private void stopTimeshift() {
        final Timeshift old = ts;
        ts = null;
        tsDelayed = false;
        tsPaused = false;
        tsSwitching = false;
        tsPendingJump = 0;
        handler.removeCallbacks(tsJumpTask);
        handler.removeCallbacks(tsTick);
        if (tsBar != null) {
            tsBar.setVisibility(View.GONE);
        }
        if (old != null) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    old.stop();
                }
            }, "borrar-grabado").start();
        }
    }

    /** Segundo de la grabación que se está viendo ahora. */
    private double tsNow() {
        if (ts == null) {
            return 0;
        }
        if (tsPaused && !Double.isNaN(tsPausedAt)) {
            return tsPausedAt;
        }
        if (tsDelayed) {
            double t = tsSessionStart;
            if (tsRenderedAt > 0) {
                t += (SystemClock.uptimeMillis() - tsRenderedAt) / 1000.0;
            }
            return Math.min(t, ts.edge());
        }
        // en vivo, el reproductor va unos tres segmentos atrás de lo último publicado
        return Math.max(ts.oldest(), ts.edge() - 3 * ts.segmentDuration());
    }

    /** ⏸ / ▶. Con datos móviles, la grabación empieza recién acá. */
    private void tsTogglePause() {
        if (channels.isEmpty() || casting) {
            return;
        }
        if (tsPaused) {
            if (ts == null || !ts.ready()) {
                String why = ts == null ? null : ts.error();
                tsPaused = false;
                if (why != null) {
                    toast("Este canal no se puede pausar: " + why);
                    stopTimeshift();
                }
                tsGoLive();
                return;
            }
            double at = Double.isNaN(tsPausedAt)
                    ? Math.min(ts.edge(), ts.oldest() + 3 * ts.segmentDuration()) // lo que se veía al pausar
                    : tsPausedAt;
            tsPlayFrom(at);
            return;
        }
        if (ts == null) {
            if (!timeshiftPossible()) {
                toast("Este canal no se puede pausar");
                return;
            }
            startTimeshiftIfPossible();
            tsPausedAt = Double.NaN;
        } else {
            tsPausedAt = ts.ready() ? tsNow() : Double.NaN;
        }
        tsPaused = true;
        try {
            if (mp != null) {
                mp.pause();
            }
        } catch (Exception ignored) {
            // si no se puede pausar, al seguir se arranca de nuevo igual
        }
        tsShowBar();
    }

    /** ⏪ / ⏩: se juntan los toques seguidos y se salta una sola vez. */
    private void tsJump(int seconds) {
        if (channels.isEmpty() || casting) {
            return;
        }
        if (ts == null) {
            if (!timeshiftPossible()) {
                toast("Este canal no se puede volver atrás");
                return;
            }
            startTimeshiftIfPossible();
            toast("Empiezo a guardar el vivo: en unos segundos se puede volver atrás");
            return;
        }
        if (!ts.ready()) {
            toast(ts.error() != null ? "Este canal no se puede volver atrás: " + ts.error()
                    : "Todavía estoy guardando el vivo, probá en unos segundos");
            return;
        }
        tsPendingJump += seconds;
        tsShowBar();
        tsLabel.setText((tsPendingJump < 0 ? "⏪ " : "⏩ ") + Math.abs(tsPendingJump) + " s");
        handler.removeCallbacks(tsJumpTask);
        handler.postDelayed(tsJumpTask, 600);
    }

    private final Runnable tsJumpTask = new Runnable() {
        @Override
        public void run() {
            if (ts == null || tsPendingJump == 0) {
                return;
            }
            double target = tsNow() + tsPendingJump;
            tsPendingJump = 0;
            double liveAt = ts.edge() - 4 * ts.segmentDuration();
            if (target >= liveAt) {
                tsGoLive();
            } else {
                tsPlayFrom(Math.max(ts.oldest(), target));
            }
        }
    };

    private void tsPlayFrom(double t) {
        String url = ts == null ? null : ts.playFrom(t);
        if (url == null) {
            toast("No pude volver atrás en este canal");
            return;
        }
        tsSessionStart = ts.sessionStart();
        tsDelayed = true;
        tsPaused = false;
        tsRenderedAt = 0;
        tsSwitching = true;
        setLoading(true);
        try {
            ensurePlayer();
            mp.reset();
            mp.setDisplay(surface.getHolder());
            mp.setDataSource(this, Uri.parse(url));
            mp.prepareAsync();
        } catch (Exception e) {
            onPlayerFailure();
            return;
        }
        handler.removeCallbacks(prepareTimeoutTask);
        handler.postDelayed(prepareTimeoutTask, PREPARE_TIMEOUT_MS);
        tsShowBar();
    }

    /** Vuelve a la señal original. Lo grabado se sigue guardando. */
    private void tsGoLive() {
        if (!tsDelayed && !tsPaused) {
            return;
        }
        tsDelayed = false;
        tsPaused = false;
        // siempre se vuelve a abrir la señal original: así se ve el vivo de verdad y no lo que quedó en pausa
        if (tsLiveUrl != null) {
            tsSwitching = true;
            setLoading(true);
            startPlayer(token, tsLiveUrl);
        }
        tsShowBar();
    }

    private final Runnable tsTick = new Runnable() {
        @Override
        public void run() {
            if (tsBar != null && tsBar.getVisibility() == View.VISIBLE) {
                tsUpdateBar();
                handler.postDelayed(this, 1000);
            }
        }
    };

    private void tsShowBar() {
        if (tsBar == null || channels.isEmpty() || casting || inPip || !(ts != null || timeshiftPossible())) {
            return;
        }
        tsBar.setVisibility(View.VISIBLE);
        tsUpdateBar();
        handler.removeCallbacks(tsTick);
        handler.postDelayed(tsTick, 1000);
        handler.removeCallbacks(hideOsd);
        if (!tsPaused) {
            handler.postDelayed(hideOsd, OSD_MS);
        }
    }

    private void tsUpdateBar() {
        if (tsBar == null) {
            return;
        }
        tsPlayBtn.setText(tsPaused ? "▶" : "⏸");
        boolean back = tsDelayed || tsPaused;
        if (tsPendingJump != 0) {
            return; // se está mostrando cuánto se va a saltar
        }
        if (tsPaused) {
            double delay = ts != null && ts.ready() && !Double.isNaN(tsPausedAt) ? ts.edge() - tsPausedAt : 0;
            tsLabel.setText(delay > 1 ? "En pausa  " + Timeshift.formatDelay(delay) : "En pausa");
        } else if (tsDelayed && ts != null) {
            tsLabel.setText(Timeshift.formatDelay(ts.edge() - tsNow()));
        } else if (ts != null && !ts.ready() && ts.error() == null) {
            tsLabel.setText("En vivo · guardando…");
        } else {
            tsLabel.setText("En vivo");
        }
        tsLiveBtn.setVisibility(back ? View.VISIBLE : View.GONE);
    }

    private void buildTimeshiftBar() {
        tsBar = new LinearLayout(this);
        tsBar.setOrientation(LinearLayout.HORIZONTAL);
        tsBar.setGravity(Gravity.CENTER_VERTICAL);
        tsBar.setPadding(dp(8), dp(6), dp(8), dp(6));
        tsBar.setBackground(round(Color.argb(200, 16, 20, 26), 28));
        TextView back = tsButton("⏪ 30", new Runnable() {
            @Override
            public void run() {
                tsJump(-30);
            }
        });
        tsPlayBtn = tsButton("⏸", new Runnable() {
            @Override
            public void run() {
                tsTogglePause();
            }
        });
        tsPlayBtn.setTextSize(isTv ? 26 : 22);
        TextView fwd = tsButton("30 ⏩", new Runnable() {
            @Override
            public void run() {
                tsJump(30);
            }
        });
        tsLabel = new TextView(this);
        tsLabel.setTextColor(Color.WHITE);
        tsLabel.setTextSize(isTv ? 18 : 15);
        tsLabel.setPadding(dp(10), 0, dp(10), 0);
        tsLabel.setMinWidth(dp(isTv ? 150 : 110));
        tsLabel.setGravity(Gravity.CENTER);
        tsLiveBtn = tsButton("🔴 Vivo", new Runnable() {
            @Override
            public void run() {
                tsGoLive();
            }
        });
        tsBar.addView(back);
        tsBar.addView(tsPlayBtn);
        tsBar.addView(fwd);
        tsBar.addView(tsLabel);
        tsBar.addView(tsLiveBtn);
        tsBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = dp(isTv ? 36 : 28);
        root.addView(tsBar, lp);
    }

    private TextView tsButton(String text, final Runnable action) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(isTv ? 20 : 17);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        b.setMinWidth(dp(isTv ? 64 : 52));
        b.setBackground(pressable(Color.TRANSPARENT, 20));
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                action.run();
                tsShowBar();
            }
        });
        return b;
    }

    // ------------------------------------------------------------------ acomodar pestañas y favoritos

    /** Cuánto hay que mantener apretado para empezar a arrastrar. */
    private static final int HOLD_MS = 1000;
    private HorizontalScrollView tabsScroll;
    private LinearLayout tabsRow;
    /** Orden de las pestañas en la barra (se guarda en "tabOrder"). */
    private int[] tabOrder = Tabs.ORDER;
    private TextView trashZone;
    /** Favorito que se está arrastrando (null: ninguno). */
    private String dragFavKey;
    /** Pestaña que se está arrastrando (-1: ninguna). */
    private int dragTab = -1;
    /** Con el control remoto: 1 = moviendo una pestaña, 2 = moviendo un favorito. */
    private int remoteMove;
    private long okDownAt;
    private boolean okHoldDone;

    /** Mantener apretado [v] HOLD_MS sin mover el dedo => [start]. El toque corto y el deslizar siguen andando igual. */
    private void holdToDrag(final View v, final Runnable start) {
        final int slop = android.view.ViewConfiguration.get(this).getScaledTouchSlop();
        final float[] down = new float[2];
        final Runnable fire = new Runnable() {
            @Override
            public void run() {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                start.run();
            }
        };
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        down[0] = e.getRawX();
                        down[1] = e.getRawY();
                        if (view == grid) {
                            gridDownPos = grid.pointToPosition((int) e.getX(), (int) e.getY());
                        }
                        handler.postDelayed(fire, HOLD_MS);
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (Math.abs(e.getRawX() - down[0]) > slop || Math.abs(e.getRawY() - down[1]) > slop) {
                            handler.removeCallbacks(fire);
                        }
                        break;
                    default:
                        handler.removeCallbacks(fire);
                        break;
                }
                return false;
            }
        });
    }

    /** Canal de la grilla donde empezó el último toque. */
    private int gridDownPos = AdapterView.INVALID_POSITION;

    /** En la pestaña Favoritos, mantener apretado un canal de la grilla HOLD_MS lo levanta para acomodarlo. */
    private void holdToDragGrid() {
        holdToDrag(grid, new Runnable() {
            @Override
            public void run() {
                int p = gridDownPos;
                if (guideTab != Tabs.FAVORITES || p == AdapterView.INVALID_POSITION || p >= adapter.items.size()) {
                    return;
                }
                View cell = grid.getChildAt(p - grid.getFirstVisiblePosition());
                if (cell != null) {
                    startFavDrag(adapter.items.get(p), cell);
                }
            }
        });
    }

    private void startTabDrag(int tab) {
        if (dragTab >= 0 || dragFavKey != null) {
            return;
        }
        TextView t = tabViews[tab];
        dragTab = tab;
        t.startDrag(android.content.ClipData.newPlainText("pestaña", Tabs.NAMES[tab]), new View.DragShadowBuilder(t),
                "tab", 0);
        t.setAlpha(0.3f);
        toast("Arrastrá " + Tabs.NAMES[tab] + " a su nuevo lugar");
    }

    private boolean onTabDrag(DragEvent ev) {
        if (dragTab < 0) {
            return false;
        }
        switch (ev.getAction()) {
            case DragEvent.ACTION_DRAG_STARTED:
                return "tab".equals(ev.getLocalState());
            case DragEvent.ACTION_DRAG_LOCATION: {
                float x = ev.getX();
                int w = tabsScroll.getWidth();
                if (x < dp(48)) {
                    tabsScroll.scrollBy(-dp(18), 0); // cerca del borde: la barra se corre sola
                } else if (x > w - dp(48)) {
                    tabsScroll.scrollBy(dp(18), 0);
                }
                float rowX = x + tabsScroll.getScrollX();
                for (int i = 0; i < tabsRow.getChildCount(); i++) {
                    View c = tabsRow.getChildAt(i);
                    if (rowX >= c.getLeft() && rowX < c.getRight()) {
                        placeTab(dragTab, i);
                        break;
                    }
                }
                return true;
            }
            case DragEvent.ACTION_DROP:
                return true;
            case DragEvent.ACTION_DRAG_ENDED:
                tabViews[dragTab].setAlpha(1f);
                dragTab = -1;
                saveTabOrder();
                return true;
            default:
                return true;
        }
    }

    /** Lleva la pestaña [tab] al lugar [to] de la barra. */
    private void placeTab(int tab, int to) {
        int from = -1;
        for (int i = 0; i < tabOrder.length; i++) {
            if (tabOrder[i] == tab) {
                from = i;
            }
        }
        if (from < 0 || from == to || to < 0 || to >= tabOrder.length) {
            return;
        }
        tabOrder = Tabs.move(tabOrder, from, to);
        View v = tabsRow.getChildAt(from);
        tabsRow.removeViewAt(from);
        tabsRow.addView(v, to);
    }

    private void saveTabOrder() {
        prefs.edit().putString("tabOrder", Tabs.orderToString(tabOrder)).apply();
    }

    private void startFavDrag(M3u.Channel c, View cell) {
        if (dragTab >= 0 || dragFavKey != null) {
            return;
        }
        dragFavKey = Sources.keyOf(c);
        cell.startDrag(android.content.ClipData.newPlainText("canal", c.name), new View.DragShadowBuilder(cell), "fav", 0);
        trashZone.setVisibility(View.VISIBLE);
        adapter.notifyDataSetChanged();
    }

    private boolean onFavDrag(DragEvent ev) {
        if (dragFavKey == null) {
            return false;
        }
        switch (ev.getAction()) {
            case DragEvent.ACTION_DRAG_STARTED:
                return "fav".equals(ev.getLocalState());
            case DragEvent.ACTION_DRAG_LOCATION: {
                int y = (int) ev.getY();
                if (y < dp(56)) {
                    grid.smoothScrollBy(-dp(30), 60); // cerca del borde: la grilla se corre sola
                } else if (y > grid.getHeight() - dp(56)) {
                    grid.smoothScrollBy(dp(30), 60);
                }
                int p = grid.pointToPosition((int) ev.getX(), y);
                if (p != AdapterView.INVALID_POSITION && p < adapter.items.size()) {
                    moveFavoriteOnto(Sources.keyOf(adapter.items.get(p)));
                }
                return true;
            }
            case DragEvent.ACTION_DROP:
                return true;
            case DragEvent.ACTION_DRAG_ENDED:
                finishFavDrag();
                return true;
            default:
                return true;
        }
    }

    /** El favorito que se arrastra pasa al lugar del de [targetKey]. */
    private void moveFavoriteOnto(String targetKey) {
        if (dragFavKey == null || dragFavKey.equals(targetKey)) {
            return;
        }
        List<String> l = Tabs.moveKey(favorites, dragFavKey, targetKey);
        if (l == favorites) {
            return;
        }
        favorites = l;
        // se rehace la lista sin volver a verificar los canales (esto pasa muchas veces mientras se arrastra)
        guideList = Tabs.build(Tabs.FAVORITES, allChannels, favorites, recents);
        guideNorm = new String[guideList.size()];
        for (int i = 0; i < guideNorm.length; i++) {
            guideNorm[i] = ChannelOrder.normOf(guideList.get(i));
        }
        guideFavs = null; // la próxima vez que se abra, se arma de nuevo
        int first = grid.getFirstVisiblePosition();
        refilter();
        grid.setSelection(first);
    }

    private boolean onTrashDrag(DragEvent ev) {
        if (dragFavKey == null) {
            return false;
        }
        switch (ev.getAction()) {
            case DragEvent.ACTION_DRAG_STARTED:
                return "fav".equals(ev.getLocalState());
            case DragEvent.ACTION_DRAG_ENTERED:
                trashZone.setBackground(round(Color.rgb(200, 60, 60), 16));
                return true;
            case DragEvent.ACTION_DRAG_EXITED:
                trashZone.setBackground(round(Color.argb(235, 70, 40, 44), 16));
                return true;
            case DragEvent.ACTION_DROP: {
                String k = dragFavKey;
                for (M3u.Channel c : guideList) {
                    if (Sources.keyOf(c).equals(k)) {
                        toggleFavorite(c); // quitado
                        break;
                    }
                }
                return true;
            }
            case DragEvent.ACTION_DRAG_ENDED:
                trashZone.setBackground(round(Color.argb(235, 70, 40, 44), 16));
                trashZone.setVisibility(View.GONE);
                return true;
            default:
                return true;
        }
    }

    /** Terminó el arrastre: se guarda el orden y, si se está mirando Favoritos, el cambio de canal sigue el orden nuevo. */
    private void finishFavDrag() {
        if (dragFavKey == null) {
            return;
        }
        dragFavKey = null;
        trashZone.setVisibility(View.GONE);
        trashZone.setBackground(round(Color.argb(235, 70, 40, 44), 16));
        writeKeys("favs", favorites);
        if (activeTab == Tabs.FAVORITES && !channels.isEmpty()) {
            useTab(Tabs.FAVORITES, channels.get(current));
        }
        int first = grid.getFirstVisiblePosition();
        loadGuide(guideTab);
        grid.setSelection(first);
    }

    // ---- con el control remoto: mantener OK 1 s sobre una pestaña o un favorito, ◀▶▲▼ para moverlo, OK para dejarlo

    /** Teclas de la guía para acomodar. true si la tecla se usó acá. */
    private boolean remoteArrange(KeyEvent e) {
        int code = e.getKeyCode();
        boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
        if (remoteMove != 0) {
            if (e.getAction() == KeyEvent.ACTION_UP) {
                if (ok && okHoldDone) {
                    okHoldDone = false; // el OK que empezó a mover: no hace nada al soltarse
                }
                return true;
            }
            if (ok || code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
                if (e.getRepeatCount() == 0) {
                    endRemoteMove();
                }
                return true;
            }
            int dx = code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0;
            int dy = code == KeyEvent.KEYCODE_DPAD_UP ? -1 : code == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : 0;
            if (dx != 0 || dy != 0) {
                remoteStep(dx, dy);
            }
            return true;
        }
        if (!ok) {
            return false;
        }
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (e.getRepeatCount() == 0) {
                okDownAt = SystemClock.uptimeMillis();
                okHoldDone = false;
                return false;
            }
            if (!okHoldDone && SystemClock.uptimeMillis() - okDownAt >= HOLD_MS && startRemoteMove()) {
                okHoldDone = true;
                return true;
            }
            return okHoldDone || guideTab == Tabs.FAVORITES && getCurrentFocus() == grid;
        }
        if (e.getAction() == KeyEvent.ACTION_UP && okHoldDone) {
            okHoldDone = false;
            return true;
        }
        return false;
    }

    private boolean startRemoteMove() {
        View f = getCurrentFocus();
        for (int t = 0; t < tabViews.length; t++) {
            if (tabViews[t] == f) {
                dragTab = t;
                remoteMove = 1;
                tabViews[t].setText("◀  " + Tabs.ICONS[t] + "  " + Tabs.NAMES[t] + "  ▶");
                toast("◀ ▶ para mover " + Tabs.NAMES[t] + " · OK para dejarla");
                return true;
            }
        }
        if (f == grid && guideTab == Tabs.FAVORITES) {
            int p = grid.getSelectedItemPosition();
            if (p != AdapterView.INVALID_POSITION && p < adapter.items.size()) {
                dragFavKey = Sources.keyOf(adapter.items.get(p));
                remoteMove = 2;
                adapter.notifyDataSetChanged();
                toast("◀ ▶ ▲ ▼ para mover " + adapter.items.get(p).name + " · OK para dejarlo");
                return true;
            }
        }
        return false;
    }

    private void remoteStep(int dx, int dy) {
        if (remoteMove == 1) {
            int from = -1;
            for (int i = 0; i < tabOrder.length; i++) {
                if (tabOrder[i] == dragTab) {
                    from = i;
                }
            }
            int to = from + dx;
            if (dx != 0 && to >= 0 && to < tabOrder.length) {
                placeTab(dragTab, to);
                tabViews[dragTab].requestFocus();
            }
            return;
        }
        int from = -1;
        for (int i = 0; i < adapter.items.size(); i++) {
            if (Sources.keyOf(adapter.items.get(i)).equals(dragFavKey)) {
                from = i;
            }
        }
        int cols = Math.max(1, grid.getNumColumns());
        int to = from + dx + dy * cols;
        if (from < 0 || to < 0 || to >= adapter.items.size()) {
            return;
        }
        moveFavoriteOnto(Sources.keyOf(adapter.items.get(to)));
        grid.setSelection(to);
    }

    private void endRemoteMove() {
        if (remoteMove == 1) {
            int t = dragTab;
            tabViews[t].setText(Tabs.ICONS[t] + "  " + Tabs.NAMES[t]);
            dragTab = -1;
            saveTabOrder();
            tabViews[t].requestFocus();
        } else if (remoteMove == 2) {
            String k = dragFavKey;
            finishFavDrag();
            for (int i = 0; i < adapter.items.size(); i++) {
                if (Sources.keyOf(adapter.items.get(i)).equals(k)) {
                    grid.setSelection(i);
                }
            }
        }
        remoteMove = 0;
        toast("Listo, quedó acomodado");
    }

    /** Muestra en la guía los canales de la pestaña [tab] (con la búsqueda y los filtros que haya). */
    private void loadGuide(int tab) {
        boolean same = tab == guideTab && guideFrom == allChannels && guideFavs == favorites && guideRecents == recents;
        guideTab = tab;
        if (!same) { // armar la pestaña y los nombres para buscar solo si cambió algo desde la última vez
            guideList = Tabs.build(tab, allChannels, favorites, recents);
            guideNorm = new String[guideList.size()];
            for (int i = 0; i < guideNorm.length; i++) {
                guideNorm[i] = ChannelOrder.normOf(guideList.get(i));
            }
            guideFrom = allChannels;
            guideFavs = favorites;
            guideRecents = recents;
        }
        scanList(guideList);
        for (int i = 0; i < tabViews.length; i++) {
            boolean on = i == tab;
            tabViews[i].setTextColor(on ? Color.BLACK : Color.WHITE);
            tabViews[i].setBackground(on ? selectedTab() : pressable(TILE, 20));
            tabViews[i].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
        refilter();
    }

    /** Elegido en la guía: se mira y el cambio de canal pasa a recorrer esa pestaña. */
    private void playFromGuide(M3u.Channel c) {
        for (M3u.Channel v : variants(c)) {
            probe.forget(v.url); // lo eligió a mano: que se pruebe de nuevo
        }
        closeSearch();
        useTab(guideTab, c);
        if (channels.isEmpty() || channels.get(current) != c) {
            useTab(Tabs.ALL, c); // por si quedó fuera de la pestaña (por ejemplo, se acaba de quitar de favoritos)
        }
        direction = 1;
        skipChain = 0;
        statusRetry = false;
        hideStatus();
        go(current);
    }

    private void openSearch() {
        if (allChannels.isEmpty()) {
            return;
        }
        searchOpen = true;
        // Con las barras del sistema visibles el teclado achica la grilla en vez de taparla. En la tele no hay barras:
        // cambiar esto solo obligaba a rearmar toda la pantalla al abrir la guía
        if (!isTv) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        }
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        searchBox.setText("");
        loadGuide(activeTab);
        searchPanel.setVisibility(View.VISIBLE);
        handler.removeCallbacks(gridRefresh);
        handler.postDelayed(gridRefresh, 3000);
        // se para en el canal que se está mirando
        int pos = channels.isEmpty() ? -1 : adapter.items.indexOf(channels.get(current));
        if (pos >= 0) {
            grid.setSelection(pos);
        }
        grid.requestFocus();
    }

    private void closeSearch() {
        if (!searchOpen) {
            return;
        }
        searchOpen = false;
        handler.removeCallbacks(gridRefresh);
        hideKeyboard();
        searchPanel.setVisibility(View.GONE);
        applyImmersive();
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(searchBox.getWindowToken(), 0);
        }
    }

    /** Muestra los canales cuyo nombre contiene todas las palabras escritas (sin importar tildes ni mayúsculas). */
    private void filter(String query) {
        String q = ChannelOrder.norm(query);
        String[] tokens = q.length() == 0 ? new String[0] : q.split(" ");
        List<M3u.Channel> found = new ArrayList<M3u.Channel>();
        List<M3u.Channel> deadOnes = new ArrayList<M3u.Channel>();
        boolean hide = hideDead() && guideTab != Tabs.FAVORITES && guideTab != Tabs.RECENT;
        M3u.Channel watching = channels.isEmpty() ? null : channels.get(current);
        for (int i = 0; i < guideNorm.length; i++) {
            M3u.Channel ch = guideList.get(i);
            if (filterCountry != null && !filterCountry.equals(ch.country)) {
                continue;
            }
            if (filterCategory != null && !Labels.hasCategory(ch.categories, filterCategory)) {
                continue;
            }
            boolean all = true;
            for (int t = 0; t < tokens.length; t++) {
                if (guideNorm[i].indexOf(tokens[t]) < 0) {
                    all = false;
                    break;
                }
            }
            if (all) {
                if (ch != watching && guideTab != Tabs.FAVORITES && guideTab != Tabs.RECENT && isDead(ch)) {
                    if (!hide) {
                        deadOnes.add(ch); // al final
                    }
                } else {
                    found.add(ch);
                }
            }
        }
        found.addAll(deadOnes);
        adapter.set(found);
        if (found.isEmpty()) {
            guideEmpty.setText(guideTab == Tabs.FAVORITES && guideList.isEmpty()
                    ? "Todavía no hay favoritos.\nMantené apretado un canal para agregarlo."
                    : guideTab == Tabs.RECENT && guideList.isEmpty() ? "Todavía no miraste ningún canal."
                    : "No hay canales con esa búsqueda o filtro.");
            guideEmpty.setVisibility(View.VISIBLE);
        } else {
            guideEmpty.setVisibility(View.GONE);
        }
    }

    private TextView makeChip(View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setTextColor(Color.WHITE);
        t.setTextSize(isTv ? 18 : 15);
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(pressable(TILE, 20));
        t.setPadding(dp(12), dp(9), dp(12), dp(9));
        t.setClickable(true);
        t.setFocusable(true);
        t.setOnClickListener(l);
        return t;
    }

    private void updateChips() {
        countryChip.setText("🌐  " + (filterCountry == null ? "Todos los países" : Labels.country(filterCountry)) + "  ▾");
        categoryChip.setText("🏷️  " + (filterCategory == null ? "Todas las categorías" : Labels.category(filterCategory)) + "  ▾");
        countryChip.setTextColor(filterCountry == null ? Color.WHITE : ACCENT);
        categoryChip.setTextColor(filterCategory == null ? Color.WHITE : ACCENT);
    }

    private void refilter() {
        updateChips();
        filter(searchBox.getText().toString());
    }

    /** Lista de países de la lista de canales (con cuántos canales tiene cada uno) para elegir uno. */
    private void pickCountry() {
        final List<Filters.Option> opts = Filters.countries(guideList);
        final android.app.Dialog[] d = new android.app.Dialog[1];
        LinearLayout box = sheetBox();
        sheetTitle(box, "🌐  País del canal", "Elegí uno para ver solo sus canales en la guía");
        View focus = addOption(box, d, "🌐", "Todos los países", guideList.size(), filterCountry == null, new Runnable() {
            @Override
            public void run() {
                filterCountry = null;
                refilter();
            }
        });
        for (int i = 0; i < opts.size(); i++) {
            final String code = opts.get(i).code;
            boolean on = code.equals(filterCountry);
            View r = addOption(box, d, "📍", Labels.country(code), opts.get(i).count, on, new Runnable() {
                @Override
                public void run() {
                    filterCountry = code;
                    refilter();
                }
            });
            if (on) {
                focus = r;
            }
        }
        d[0] = sheet(box, false);
        if (isTv) {
            focus.requestFocus();
        }
    }

    /** Lo mismo con las categorías (un canal puede tener varias: "News;Sports"). */
    private void pickCategory() {
        final List<Filters.Option> opts = Filters.categories(guideList);
        final android.app.Dialog[] d = new android.app.Dialog[1];
        LinearLayout box = sheetBox();
        sheetTitle(box, "🏷️  Categoría del canal", "Elegí una para ver solo esos canales en la guía");
        View focus = addOption(box, d, "🏷️", "Todas las categorías", guideList.size(), filterCategory == null, new Runnable() {
            @Override
            public void run() {
                filterCategory = null;
                refilter();
            }
        });
        for (int i = 0; i < opts.size(); i++) {
            final String cat = opts.get(i).code;
            boolean on = cat.equals(filterCategory);
            View r = addOption(box, d, "📂", Labels.category(cat), opts.get(i).count, on, new Runnable() {
                @Override
                public void run() {
                    filterCategory = cat;
                    refilter();
                }
            });
            if (on) {
                focus = r;
            }
        }
        d[0] = sheet(box, false);
        if (isTv) {
            focus.requestFocus();
        }
    }

    /** Una opción de los filtros de la guía: cierra la hoja y aplica el filtro. La elegida lleva ✅. */
    private View addOption(LinearLayout box, final android.app.Dialog[] d, String icon, String label, int count,
            boolean selected, final Runnable action) {
        View r = row(selected ? "✅" : icon, label, count == 1 ? "1 canal" : count + " canales", null, new Runnable() {
            @Override
            public void run() {
                if (d[0] != null) {
                    d[0].dismiss();
                }
                action.run();
            }
        });
        addRow(box, r);
        return r;
    }

    private final class GuideAdapter extends BaseAdapter {
        List<M3u.Channel> items = new ArrayList<M3u.Channel>();

        void set(List<M3u.Channel> l) {
            items = l;
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Object getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Cell cell;
            if (convertView != null && convertView.getTag() instanceof Cell) {
                cell = (Cell) convertView.getTag();
            } else {
                cell = new Cell();
            }
            M3u.Channel c = items.get(position);
            boolean dead = true;
            for (M3u.Channel v : variants(c)) {
                if (probe.state(v.url) != StreamProbe.DEAD) {
                    dead = false;
                    break;
                }
            }
            boolean stream = Streaming.isStreaming(c);
            boolean onAir = false;
            if (stream) {
                for (M3u.Channel v : variants(c)) {
                    if (probe.state(v.url) == StreamProbe.ALIVE) {
                        onAir = true;
                        break;
                    }
                }
            }
            boolean now = !channels.isEmpty() && channels.get(current) == c;
            cell.name.setText((isFavorite(c) ? "★ " : "") + c.name);
            cell.name.setTextColor(now ? ACCENT : dead ? Color.argb(110, 255, 255, 255) : Color.WHITE);
            StringBuilder sub = new StringBuilder();
            if (c.country.length() > 0) {
                sub.append(c.country.toUpperCase());
            }
            if (stream && onAir && !now) {
                sub.append(sub.length() > 0 ? " · " : "").append("🔴 en vivo");
            } else if (dead) {
                sub.append(sub.length() > 0 ? " · " : "").append(stream ? "fuera del aire ahora" : "sin señal");
            } else if (now) {
                sub.append(sub.length() > 0 ? " · " : "").append("viendo");
            }
            cell.sub.setText(sub.toString());
            Epg.Prog[] nn = Epg.nowNext(progsOf(c), System.currentTimeMillis());
            cell.now.setText(nn[0] != null ? "▶ " + nn[0].title : "");
            cell.now.setVisibility(nn[0] != null ? View.VISIBLE : View.GONE);
            cell.initials.setText(initials(c.name));
            logos.load(c.logo, cell.logo, cell.initials);
            boolean moving = dragFavKey != null && dragFavKey.equals(Sources.keyOf(c));
            cell.root.setAlpha(moving ? 0.3f : dead ? 0.55f : 1f);
            return cell.root;
        }
    }

    /** Una casilla de la grilla: logo (o iniciales si no hay) + nombre + país / estado. */
    private final class Cell {
        final LinearLayout root;
        final ImageView logo;
        final TextView initials;
        final TextView name;
        final TextView sub;
        final TextView now;

        Cell() {
            root = new LinearLayout(MainActivity.this);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackground(round(Color.rgb(30, 35, 44), 12));
            root.setPadding(dp(6), dp(6), dp(6), dp(6));
            FrameLayout box = new FrameLayout(MainActivity.this);
            box.setBackground(round(Color.rgb(40, 46, 57), 9));
            initials = new TextView(MainActivity.this);
            initials.setTextColor(Color.argb(150, 255, 255, 255));
            initials.setTextSize(isTv ? 24 : 20);
            initials.setTypeface(Typeface.DEFAULT_BOLD);
            initials.setGravity(Gravity.CENTER);
            box.addView(initials, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            logo = new ImageView(MainActivity.this);
            logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
            logo.setPadding(dp(6), dp(6), dp(6), dp(6));
            logo.setBackgroundColor(Color.TRANSPARENT);
            box.addView(logo, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            root.addView(box, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(isTv ? 72 : 58)));
            name = new TextView(MainActivity.this);
            name.setTextSize(isTv ? 16 : 13);
            name.setMaxLines(2);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setPadding(0, dp(4), 0, 0);
            root.addView(name);
            sub = new TextView(MainActivity.this);
            sub.setTextSize(isTv ? 13 : 11);
            sub.setTextColor(Color.argb(150, 255, 255, 255));
            sub.setSingleLine(true);
            root.addView(sub);
            now = new TextView(MainActivity.this);
            now.setTextSize(isTv ? 13 : 11);
            now.setTextColor(Color.rgb(150, 205, 255));
            now.setSingleLine(true);
            now.setEllipsize(android.text.TextUtils.TruncateAt.END);
            root.addView(now);
            root.setTag(this);
        }
    }

    private static String initials(String name) {
        String n = ChannelOrder.norm(name);
        StringBuilder b = new StringBuilder();
        for (String w : n.split(" ")) {
            if (w.length() > 0 && b.length() < 3) {
                b.append(Character.toUpperCase(w.charAt(0)));
            }
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ menú

    private static final int M_SEARCH = 1;
    private static final int M_HIDE_CHANNEL = 90;
    private static final int M_PIP = 2;
    private static final int M_PIP_AUTO = 3;
    private static final int M_CAST = 4;
    private static final int M_REFRESH = 5;
    private static final int M_RETRY_DEAD = 6;
    private static final int M_SOURCES = 7;
    private static final int M_FAV = 8;
    private static final int M_SCHEDULE = 9;
    private static final int M_PREV = 10;
    private static final int M_SLEEP = 11;
    private static final int M_HIDE_DEAD = 12;
    private static final int M_RESUME = 13;
    private static final int M_DIAG = 14;
    private static final int M_SETTINGS = 15;

    // ------------------------------------------------------------------ estilo

    /** Celeste (de la bandera) para lo elegido / resaltado. */
    private static final int ACCENT = Color.rgb(108, 180, 238);
    private static final int SHEET = Color.rgb(24, 28, 35);
    private static final int TILE = Color.rgb(38, 44, 55);
    /** Fondo de lo que tiene el foco en la tele. */
    private static final int FOCUS_TV = Color.rgb(36, 98, 160);

    private android.graphics.drawable.GradientDrawable round(int color, int radiusDp) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    /** Fondo redondeado que se aclara al tocar y se marca en celeste con el control remoto. */
    private android.graphics.drawable.StateListDrawable pressable(int color, int radiusDp) {
        android.graphics.drawable.StateListDrawable st = new android.graphics.drawable.StateListDrawable();
        android.graphics.drawable.GradientDrawable pressed = round(Color.rgb(Math.min(255, Color.red(color) + 30),
                Math.min(255, Color.green(color) + 30), Math.min(255, Color.blue(color) + 34)), radiusDp);
        android.graphics.drawable.GradientDrawable focused = round(Color.rgb(Math.min(255, Color.red(color) + 18),
                Math.min(255, Color.green(color) + 22), Math.min(255, Color.blue(color) + 30)), radiusDp);
        if (isTv) { // con el control el foco tiene que verse de lejos: azul lleno y borde blanco
            focused = round(FOCUS_TV, radiusDp);
            focused.setStroke(dp(3), Color.WHITE);
        } else {
            focused.setStroke(dp(2), ACCENT);
        }
        st.addState(new int[] {android.R.attr.state_pressed}, pressed);
        st.addState(new int[] {android.R.attr.state_focused}, focused);
        st.addState(new int[] {}, round(color, radiusDp));
        return st;
    }

    /** Pestaña elegida de la guía: celeste; en la tele, con borde blanco cuando además tiene el foco. */
    private android.graphics.drawable.Drawable selectedTab() {
        if (!isTv) {
            return round(ACCENT, 20);
        }
        android.graphics.drawable.StateListDrawable st = new android.graphics.drawable.StateListDrawable();
        android.graphics.drawable.GradientDrawable focused = round(ACCENT, 20);
        focused.setStroke(dp(3), Color.WHITE);
        st.addState(new int[] {android.R.attr.state_focused}, focused);
        st.addState(new int[] {}, round(ACCENT, 20));
        return st;
    }

    /** Panel con estilo propio: abajo en el celular (como una hoja que sube), al centro en la TV. */
    private android.app.Dialog sheet(View content, final boolean isMainMenu) {
        return sheet(content, isMainMenu, null);
    }

    private android.app.Dialog sheet(View content, final boolean isMainMenu, final Runnable onClose) {
        if (currentSheet != null && currentSheet.isShowing()) {
            currentSheet.dismiss(); // una hoja por vez: la nueva reemplaza a la anterior (antes quedaban apiladas)
        }
        final android.app.Dialog d = new android.app.Dialog(this);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        // nunca más alta que el 88 % de la pantalla: si el contenido no entra, se desliza (antes quedaba cortado abajo)
        final int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.88f);
        android.widget.ScrollView sv = new android.widget.ScrollView(this) {
            @Override
            protected void onMeasure(int widthSpec, int heightSpec) {
                super.onMeasure(widthSpec, View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST));
            }
        };
        sv.setFillViewport(true);
        sv.setClipToPadding(false);
        sv.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets insets) {
                v.setPadding(0, 0, 0, insets.getSystemWindowInsetBottom()); // lo de abajo no queda bajo la barra
                return insets;
            }
        });
        sv.addView(content);
        content.setBackground(round(SHEET, 22));
        d.setContentView(sv);
        d.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialog) {
                if (currentSheet == d) {
                    currentSheet = null;
                }
                if (isMainMenu) {
                    menuOpen = false;
                }
                if (onClose != null) {
                    onClose.run();
                }
                if (!searchOpen) {
                    applyImmersive();
                }
            }
        });
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setDimAmount(0.55f);
            // el tamaño antes de mostrarla (antes iba después y la hoja se medía y dibujaba dos veces)
            if (isTv) {
                w.setLayout(dp(isMainMenu ? 820 : 640), ViewGroup.LayoutParams.WRAP_CONTENT);
                w.setGravity(Gravity.CENTER);
                w.setWindowAnimations(0); // en la tele aparece al instante, sin la animación de entrada
            } else {
                w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                w.setGravity(Gravity.BOTTOM);
            }
        }
        if (isTv && isMainMenu) {
            d.setOnKeyListener(new DialogInterface.OnKeyListener() {
                @Override
                public boolean onKey(DialogInterface dialog, int keyCode, KeyEvent event) {
                    int action = TvKeys.action(keyCode);
                    if (action == TvKeys.NONE && keyCode != KeyEvent.KEYCODE_MENU) {
                        return false;
                    }
                    if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                        d.dismiss(); // MENÚ cierra el menú; una de colores lo cierra y hace lo suyo
                        if (action != TvKeys.NONE) {
                            onColorKey(action);
                        }
                    }
                    return true;
                }
            });
        }
        currentSheet = d;
        d.show();
        return d;
    }

    /** La hoja abierta ahora (para que una nueva la reemplace en vez de quedar encima). */
    private android.app.Dialog currentSheet;

    /** Interruptor con aspecto Material (palanca celeste), sin el textito "ACTIVADO" que mostraba el tema viejo. */
    private android.widget.Switch makeSwitch() {
        android.widget.Switch sw = new android.widget.Switch(
                new android.view.ContextThemeWrapper(this, android.R.style.Theme_Material));
        sw.setShowText(false);
        sw.setTextOn("");
        sw.setTextOff("");
        sw.setText(null);
        if (Build.VERSION.SDK_INT >= 23) {
            int[][] states = {{android.R.attr.state_checked}, {}};
            sw.setThumbTintList(new android.content.res.ColorStateList(states, new int[] {ACCENT, Color.rgb(190, 196, 206)}));
            sw.setTrackTintList(new android.content.res.ColorStateList(states,
                    new int[] {Color.argb(140, Color.red(ACCENT), Color.green(ACCENT), Color.blue(ACCENT)),
                        Color.argb(90, 255, 255, 255)}));
        }
        return sw;
    }

    private LinearLayout sheetBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(10), dp(18), dp(18));
        if (!isTv) { // la "manija" de la hoja
            View grip = new View(this);
            grip.setBackground(round(Color.argb(90, 255, 255, 255), 3));
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(40), dp(5));
            glp.gravity = Gravity.CENTER_HORIZONTAL;
            glp.bottomMargin = dp(12);
            box.addView(grip, glp);
        } else {
            box.setPadding(dp(22), dp(20), dp(22), dp(20));
        }
        return box;
    }

    /** Título de la hoja y, si hay, el texto chico de abajo (que se devuelve para poder cambiarlo). */
    private TextView sheetTitle(LinearLayout box, String title, String sub) {
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(isTv ? 24 : 20);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(t);
        if (sub != null && sub.length() > 0) {
            TextView st = new TextView(this);
            st.setText(sub);
            st.setTextColor(Color.argb(170, 255, 255, 255));
            st.setTextSize(isTv ? 16 : 13);
            st.setMaxLines(3);
            st.setPadding(0, dp(4), 0, 0);
            box.addView(st);
            return st;
        }
        return null;
    }

    private void sectionLabel(LinearLayout box, String text) {
        TextView t = new TextView(this);
        t.setText(text.toUpperCase());
        t.setTextColor(Color.argb(120, 255, 255, 255));
        t.setTextSize(isTv ? 13 : 11);
        t.setLetterSpacing(0.12f);
        t.setPadding(dp(4), dp(18), 0, dp(8));
        box.addView(t);
    }

    /** Un botón grande con ícono (para lo que más se usa). */
    private View tile(String icon, String label, boolean enabled, final Runnable action) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(4), dp(12), dp(4), dp(10));
        t.setBackground(pressable(TILE, 16));
        TextView ic = new TextView(this);
        ic.setText(icon);
        ic.setTextSize(isTv ? 30 : 26);
        ic.setGravity(Gravity.CENTER);
        t.addView(ic);
        TextView lb = new TextView(this);
        lb.setText(label);
        lb.setTextColor(Color.WHITE);
        lb.setTextSize(isTv ? 14 : 12);
        lb.setGravity(Gravity.CENTER);
        lb.setMaxLines(2);
        lb.setPadding(0, dp(6), 0, 0);
        t.addView(lb);
        t.setFocusable(enabled);
        t.setClickable(enabled);
        t.setAlpha(enabled ? 1f : 0.35f);
        if (enabled) {
            t.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    action.run();
                }
            });
        }
        return t;
    }

    private void tileGrid(LinearLayout box, List<View> tiles) {
        int cols = 4;
        LinearLayout row = null;
        for (int i = 0; i < tiles.size(); i++) {
            if (i % cols == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(8);
                box.addView(row, rlp);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            lp.rightMargin = i % cols == cols - 1 ? 0 : dp(8);
            row.addView(tiles.get(i), lp);
        }
        int rest = tiles.size() % cols;
        if (rest != 0 && row != null) { // casilleros vacíos para que todos midan lo mismo
            for (int k = rest; k < cols; k++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 1, 1f);
                lp.rightMargin = k == cols - 1 ? 0 : dp(8);
                row.addView(new View(this), lp);
            }
        }
    }

    /** Una fila: ícono, texto, detalle a la derecha (o un interruptor). */
    private View row(String icon, String label, String detail, final android.widget.Switch sw, final Runnable action) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(14), dp(isTv ? 14 : 12), dp(14), dp(isTv ? 14 : 12));
        r.setBackground(pressable(TILE, 14));
        TextView ic = new TextView(this);
        ic.setText(icon);
        ic.setTextSize(isTv ? 22 : 19);
        ic.setGravity(Gravity.CENTER);
        r.addView(ic, new LinearLayout.LayoutParams(dp(isTv ? 40 : 34), ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(10), 0, dp(8), 0);
        TextView lb = new TextView(this);
        lb.setText(label);
        lb.setTextColor(Color.WHITE);
        lb.setTextSize(isTv ? 18 : 15);
        texts.addView(lb);
        if (detail != null && detail.length() > 0) {
            TextView dt = new TextView(this);
            dt.setText(detail);
            dt.setTextColor(Color.argb(150, 255, 255, 255));
            dt.setTextSize(isTv ? 14 : 12);
            texts.addView(dt);
        }
        r.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (sw != null) {
            sw.setFocusable(false);
            sw.setClickable(false);
            r.addView(sw);
        } else {
            TextView chev = new TextView(this);
            chev.setText("›");
            chev.setTextColor(Color.argb(120, 255, 255, 255));
            chev.setTextSize(isTv ? 24 : 22);
            r.addView(chev);
        }
        r.setFocusable(true);
        r.setClickable(true);
        r.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (sw != null) {
                    sw.setChecked(!sw.isChecked());
                }
                action.run();
            }
        });
        return r;
    }

    private void addRow(LinearLayout box, View r) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        box.addView(r, lp);
    }

    /** Hace [id] del menú después de cerrar el panel. */
    private Runnable choose(final android.app.Dialog[] d, final int id) {
        return new Runnable() {
            @Override
            public void run() {
                if (d[0] != null) {
                    d[0].dismiss();
                }
                onMenuChoice(id);
            }
        };
    }

    private void openMenu() {
        if (menuOpen || inPip || searchOpen) {
            return;
        }
        if (isTv) {
            openTvMenu();
            return;
        }
        final android.app.Dialog[] d = new android.app.Dialog[1];
        LinearLayout box = sheetBox();
        String sub = null;
        M3u.Channel c = channels.isEmpty() ? null : channels.get(current);
        if (c != null) {
            sub = "▶  " + (current + 1) + "  " + c.name + "\n" + Tabs.ICONS[activeTab] + "  " + Tabs.NAMES[activeTab]
                    + " · " + (current + 1) + " de " + channels.size();
            String now = nowLine(c);
            if (now != null) {
                sub += "\n" + now.split("\n")[0];
            }
        }
        if (casting) {
            sub = (sub == null ? "" : sub + "\n") + "📡  Transmitiendo a " + cast.deviceName();
        }
        sheetTitle(box, "📺  TV Canales", sub);

        sectionLabel(box, "Mirar");
        List<View> tiles = new ArrayList<View>();
        tiles.add(tile("🔍", "Guía", true, choose(d, M_SEARCH)));
        tiles.add(tile(casting ? "⏹️" : "📡", casting ? "Dejar de transmitir" : "Chromecast / TV", true, choose(d, M_CAST)));
        boolean fav = c != null && isFavorite(c);
        tiles.add(tile(fav ? "💛" : "⭐", fav ? "Quitar fav." : "Favorito", c != null, choose(d, M_FAV)));
        tiles.add(tile("📅", "Programa", c != null && progsOf(c) != null, choose(d, M_SCHEDULE)));
        boolean hasPrev = prevKey != null; // si ya no está en la lista, goPrevious lo avisa (antes se buscaba entre todos al abrir)
        tiles.add(tile("↩️", "Anterior", hasPrev, choose(d, M_PREV)));
        if (pipSupported() && !casting) {
            tiles.add(tile("🖼️", "Flotante", true, choose(d, M_PIP)));
        }
        tiles.add(tile("⏰", sleepAt > 0 ? Math.max(1, (sleepAt - System.currentTimeMillis()) / 60000) + " min" : "Apagado",
                true, choose(d, M_SLEEP)));
        tileGrid(box, tiles);

        sectionLabel(box, "Canales");
        int on = 0;
        for (Sources.Source src : Sources.ALL) {
            if (sourceOn(src)) {
                on++;
            }
        }
        addRow(box, row("➕", "Fuentes de canales", (on + 1) + " listas activas · " + allChannels.size() + " canales",
                null, choose(d, M_SOURCES)));
        addRow(box, row("🔄", "Actualizar lista", "Vuelve a bajar canales y guía de programación", null, choose(d, M_REFRESH)));
        addRow(box, row("⚙️", "Ajustes", null, null, choose(d, M_SETTINGS)));
        addRow(box, row("📊", "Estado y diagnóstico", null, null, choose(d, M_DIAG)));

        menuOpen = true;
        d[0] = sheet(box, true);
        if (isTv && !tiles.isEmpty()) {
            tiles.get(0).requestFocus();
        }
    }

    /**
     * El menú en la tele: dos columnas de filas simples (▲▼ dentro de cada una, ◀▶ para pasar de una a la otra), sin
     * grilla de botones. Lo que más se usa a la izquierda, con el punto de la tecla de colores que hace lo mismo.
     */
    private void openTvMenu() {
        final android.app.Dialog[] d = new android.app.Dialog[1];
        LinearLayout box = sheetBox();
        M3u.Channel c = channels.isEmpty() ? null : channels.get(current);
        String title = "📺  TV Canales";
        String sub = null;
        if (c != null) {
            title = "▶  " + (current + 1) + "  " + c.name;
            sub = Tabs.ICONS[activeTab] + "  " + Tabs.NAMES[activeTab] + " · " + (current + 1) + " de " + channels.size();
            String now = nowLine(c);
            if (now != null) {
                sub += "\n" + now.split("\n")[0];
            }
        }
        if (casting) {
            sub = (sub == null ? "" : sub + "\n") + "📡  Transmitiendo a " + cast.deviceName();
        }
        sheetTitle(box, title, sub);

        LinearLayout cols = new LinearLayout(this);
        cols.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        llp.rightMargin = dp(14);
        cols.addView(left, llp);
        cols.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(cols);

        sectionLabel(left, "Este canal");
        View first = tvRow(left, "🔍", "Guía de canales", TvKeys.GUIDE, choose(d, M_SEARCH));
        if (c != null && !casting && (ts != null || timeshiftPossible())) {
            tvRow(left, tsPaused ? "▶️" : "⏸️", tsPaused ? "Seguir mirando" : "Pausar", TvKeys.NONE, new Runnable() {
                @Override
                public void run() {
                    d[0].dismiss();
                    tsTogglePause();
                }
            });
            tvRow(left, "⏪", "Volver 30 segundos", TvKeys.NONE, new Runnable() {
                @Override
                public void run() {
                    d[0].dismiss();
                    tsJump(-30);
                }
            });
            if (tsDelayed || tsPaused) {
                tvRow(left, "🔴", "Ir al vivo", TvKeys.NONE, new Runnable() {
                    @Override
                    public void run() {
                        d[0].dismiss();
                        tsGoLive();
                    }
                });
            }
        }
        if (c != null) {
            boolean fav = isFavorite(c);
            tvRow(left, fav ? "💛" : "⭐", fav ? "Quitar de favoritos" : "Agregar a favoritos", TvKeys.FAVORITE, choose(d, M_FAV));
            tvRow(left, "🙈", "Ocultar este canal", TvKeys.HIDE, choose(d, M_HIDE_CHANNEL));
        }
        if (prevKey != null) {
            tvRow(left, "↩️", "Canal anterior", TvKeys.PREVIOUS, choose(d, M_PREV));
        }
        if (c != null && progsOf(c) != null) {
            tvRow(left, "📅", "Programación", TvKeys.NONE, choose(d, M_SCHEDULE));
        }
        tvRow(left, "⏰", sleepAt > 0 ? "Se apaga en " + Math.max(1, (sleepAt - System.currentTimeMillis()) / 60000) + " min"
                : "Apagado automático", TvKeys.NONE, choose(d, M_SLEEP));

        sectionLabel(right, "Más opciones");
        tvRow(right, "⚙️", "Ajustes", TvKeys.NONE, choose(d, M_SETTINGS));
        tvRow(right, casting ? "⏹️" : "📡", casting ? "Dejar de transmitir" : "Chromecast / otra TV", TvKeys.NONE,
                choose(d, M_CAST));
        if (pipSupported() && !casting) {
            tvRow(right, "🖼️", "Ventana flotante", TvKeys.NONE, choose(d, M_PIP));
        }
        tvRow(right, "➕", "Fuentes de canales", TvKeys.NONE, choose(d, M_SOURCES));
        tvRow(right, "🔄", "Actualizar lista", TvKeys.NONE, choose(d, M_REFRESH));
        tvRow(right, "📊", "Estado y diagnóstico", TvKeys.NONE, choose(d, M_DIAG));

        menuOpen = true;
        d[0] = sheet(box, true);
        first.requestFocus();
    }

    /** Una fila del menú de la tele: una sola línea, y a la derecha el punto de la tecla de colores que hace lo mismo. */
    private View tvRow(LinearLayout col, String icon, String label, int colorKey, final Runnable action) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(12), dp(9), dp(12), dp(9));
        r.setBackground(pressable(TILE, 12));
        TextView ic = new TextView(this);
        ic.setText(icon);
        ic.setTextSize(20);
        ic.setGravity(Gravity.CENTER);
        r.addView(ic, new LinearLayout.LayoutParams(dp(36), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView lb = new TextView(this);
        lb.setText(label);
        lb.setTextColor(Color.WHITE);
        lb.setTextSize(18);
        lb.setSingleLine(true);
        lb.setEllipsize(android.text.TextUtils.TruncateAt.END);
        lb.setPadding(dp(8), 0, dp(8), 0);
        r.addView(lb, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        String dot = TvKeys.dot(colorKey);
        if (dot.length() > 0) {
            TextView k = new TextView(this);
            k.setText(dot);
            k.setTextSize(14);
            r.addView(k);
        }
        r.setFocusable(true);
        r.setClickable(true);
        r.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                action.run();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        col.addView(r, lp);
        return r;
    }

    // ------------------------------------------------------------------ teclas de colores y canales ocultos

    /** Una tecla de colores: sobre el canal que se mira o, con la guía abierta, sobre el canal marcado. */
    private void onColorKey(int action) {
        if (inPip || remoteMove != 0) {
            return;
        }
        switch (action) {
            case TvKeys.HIDE:
                hideChannel(colorTarget());
                break;
            case TvKeys.FAVORITE: {
                M3u.Channel c = colorTarget();
                if (c == null) {
                    break;
                }
                toggleFavorite(c);
                if (searchOpen) {
                    reloadGuideKeepingSpot();
                } else {
                    showOsd(null, false);
                }
                break;
            }
            case TvKeys.PREVIOUS:
                closeSearch();
                goPrevious();
                break;
            case TvKeys.GUIDE:
                if (searchOpen) {
                    closeSearch();
                } else {
                    openSearch();
                }
                break;
            default:
                break;
        }
    }

    /** El canal sobre el que actúa una tecla de colores, o null (con un aviso) si en la guía no hay ninguno marcado. */
    private M3u.Channel colorTarget() {
        if (!searchOpen) {
            return channels.isEmpty() ? null : channels.get(current);
        }
        int p = grid.getSelectedItemPosition();
        if (getCurrentFocus() != grid || p == AdapterView.INVALID_POSITION || p >= adapter.items.size()) {
            toast("Bajá hasta un canal de la guía y apretá la tecla de nuevo");
            return null;
        }
        return adapter.items.get(p);
    }

    /** Rearma la guía (por ejemplo después de ocultar o cambiar un favorito) sin perder el lugar en la grilla. */
    private void reloadGuideKeepingSpot() {
        int p = grid.getSelectedItemPosition();
        guideFavs = null; // obliga a rearmarla
        loadGuide(guideTab);
        if (p != AdapterView.INVALID_POSITION && adapter.getCount() > 0) {
            grid.setSelection(Math.min(p, adapter.getCount() - 1));
        }
    }

    /** Roja: oculta el canal en todas las pestañas. Otra roja enseguida lo deshace. */
    private void hideChannel(M3u.Channel c) {
        long now = SystemClock.uptimeMillis();
        if (TvKeys.isUndo(lastHiddenKey, lastHiddenAt, now)) {
            String k = lastHiddenKey;
            lastHiddenKey = null;
            showHidden(k);
            toast("Listo, ese canal vuelve a aparecer");
            return;
        }
        if (c == null) {
            return;
        }
        boolean watching = !channels.isEmpty() && channels.get(current) == c;
        if (watching && channels.size() > 1) {
            changeChannel(1); // se pasa al siguiente antes de sacarlo de la lista
        }
        String k = Sources.keyOf(c);
        hidden = TvKeys.hide(hidden, k);
        writeKeys("hidden", hidden);
        setAll(fullChannels);
        if (searchOpen) {
            reloadGuideKeepingSpot();
        }
        lastHiddenKey = k;
        lastHiddenAt = now;
        log("Canal oculto: " + c.name);
        toast("🙈 " + c.name + " oculto. 🔴 otra vez para deshacerlo. Se vuelve a mostrar en Ajustes → Canales ocultos");
    }

    /** Vuelve a mostrar un canal oculto. */
    private void showHidden(String key) {
        hidden = TvKeys.unhide(hidden, key);
        writeKeys("hidden", hidden);
        setAll(fullChannels);
        if (searchOpen) {
            reloadGuideKeepingSpot();
        }
    }

    /** Ajustes → Canales ocultos: la lista, para volver a mostrar uno o todos. */
    private void openHiddenList() {
        if (hidden.isEmpty()) {
            toast(isTv ? "No hay canales ocultos. Con la tecla roja del control se oculta el que estás mirando"
                    : "No hay canales ocultos");
            return;
        }
        java.util.Map<String, M3u.Channel> byKey = new java.util.HashMap<String, M3u.Channel>();
        for (int i = 0; i < fullChannels.size(); i++) {
            byKey.put(Sources.keyOf(fullChannels.get(i)), fullChannels.get(i));
        }
        final android.app.Dialog[] d = new android.app.Dialog[1];
        LinearLayout box = sheetBox();
        sheetTitle(box, "🙈  Canales ocultos", "No aparecen en la guía ni al cambiar de canal. Elegí uno para que vuelva");
        View first = row("👁️", "Mostrar todos de nuevo", hidden.size() == 1 ? "1 canal" : hidden.size() + " canales", null,
                new Runnable() {
                    @Override
                    public void run() {
                        d[0].dismiss();
                        hidden = new ArrayList<String>();
                        writeKeys("hidden", hidden);
                        setAll(fullChannels);
                        toast("Volvieron a aparecer todos los canales ocultos");
                    }
                });
        addRow(box, first);
        for (int i = 0; i < hidden.size(); i++) {
            final String k = hidden.get(i);
            M3u.Channel c = byKey.get(k);
            final String name = c != null ? c.name : TvKeys.nameFromKey(k);
            addRow(box, row("📺", name, c == null ? "Hoy no está en ninguna lista" : "Mostrar de nuevo", null, new Runnable() {
                @Override
                public void run() {
                    d[0].dismiss();
                    showHidden(k);
                    toast(name + " vuelve a aparecer");
                }
            }));
        }
        d[0] = sheet(box, false);
        if (isTv) {
            first.requestFocus();
        }
    }

    /** Ajustes: interruptores. */
    private void openSettings() {
        LinearLayout box = sheetBox();
        sheetTitle(box, "⚙️  Ajustes", null);
        sectionLabel(box, "Canales");
        final android.widget.Switch hide = makeSwitch();
        hide.setChecked(hideDead());
        View first = row("🙈", "Ocultar canales sin señal", "Si no, van grises al final de la guía", hide, new Runnable() {
            @Override
            public void run() {
                prefs.edit().putBoolean("hideDead", hide.isChecked()).apply();
                setAll(fullChannels);
            }
        });
        addRow(box, first);
        if (isTv || !hidden.isEmpty()) {
            addRow(box, row("🙈", "Canales ocultos", hidden.isEmpty() ? "Ninguno. La tecla roja del control oculta el canal"
                    : (hidden.size() == 1 ? "1 canal" : hidden.size() + " canales") + " · elegí cuál vuelve", null,
                    new Runnable() {
                        @Override
                        public void run() {
                            openHiddenList(); // reemplaza a la hoja de Ajustes
                        }
                    }));
        }
        addRow(box, row("🔁", "Volver a probar los canales sin señal", null, null, new Runnable() {
            @Override
            public void run() {
                forgetDeadChannels();
            }
        }));
        final android.widget.Switch resume = makeSwitch();
        resume.setChecked(prefs.getBoolean("resumeLast", true));
        addRow(box, row("▶️", "Al abrir, seguir con el último canal", "Si no, empieza por el primero (El Trece)", resume,
                new Runnable() {
                    @Override
                    public void run() {
                        prefs.edit().putBoolean("resumeLast", resume.isChecked()).apply();
                    }
                }));
        sectionLabel(box, "Reproducción");
        final android.widget.Switch preSw = makeSwitch();
        preSw.setChecked(preloadOn());
        addRow(box, row("⏭️", "Precargar el canal siguiente", "Cambio al instante. Usa más Wi-Fi; con datos móviles nunca precarga",
                preSw, new Runnable() {
                    @Override
                    public void run() {
                        prefs.edit().putBoolean(Preload.PREF, preSw.isChecked()).apply();
                        log("Precarga " + (preSw.isChecked() ? "prendida" : "apagada") + " en Ajustes");
                        if (preSw.isChecked()) {
                            schedulePreload();
                        } else {
                            handler.removeCallbacks(preloadTask);
                            releasePre();
                        }
                    }
                }));
        sectionLabel(box, "Actualizaciones");
        addRow(box, row("⬇️", "Buscar actualización", "Tenés la versión " + myVersionName() + ". Se fija sola cada 12 horas",
                null, new Runnable() {
                    @Override
                    public void run() {
                        toast("Buscando versión nueva…");
                        checkUpdate(true);
                    }
                }));
        if (pipSupported()) {
            sectionLabel(box, "Ventana flotante");
            final android.widget.Switch pip = makeSwitch();
            pip.setChecked(prefs.getBoolean("autoPip", false));
            addRow(box, row("🖼️", "Al salir de la app, seguir en ventana flotante", null, pip, new Runnable() {
                @Override
                public void run() {
                    prefs.edit().putBoolean("autoPip", pip.isChecked()).apply();
                }
            }));
        }
        sectionLabel(box, "Pasar a otro equipo");
        final android.app.Dialog[] d = new android.app.Dialog[1];
        addRow(box, row("📤", "Exportar favoritos y ajustes", "Un código para mandarte por WhatsApp, mail o notas", null,
                new Runnable() {
                    @Override
                    public void run() {
                        d[0].dismiss();
                        exportSettings();
                    }
                }));
        addRow(box, row("📲", "Recibir desde el celular", "Se pega el código en el navegador del celular, con el mismo Wi-Fi",
                null, new Runnable() {
                    @Override
                    public void run() {
                        d[0].dismiss();
                        receiveFromPhone();
                    }
                }));
        addRow(box, row("📥", "Importar el código copiado", "Si copiaste el código en este equipo", null, new Runnable() {
            @Override
            public void run() {
                d[0].dismiss();
                importFromClipboard();
            }
        }));
        d[0] = sheet(box, false);
        if (isTv) {
            first.requestFocus();
        }
    }

    // ------------------------------------------------------------------ exportar e importar favoritos y ajustes

    private void exportSettings() {
        Backup.Data data = Backup.fromPrefs(prefs.getAll());
        if (data.isEmpty()) {
            toast("Todavía no hay favoritos ni ajustes para exportar");
            return;
        }
        final String text = "Mis favoritos y ajustes de TV Canales (" + Backup.summary(data) + "). Para pasarlos, en el"
                + " otro equipo: Ajustes → Recibir desde el celular, o copiá este mensaje y Ajustes → Importar el código"
                + " copiado.\n\n" + Backup.encode(data);
        final android.app.Dialog[] d = new android.app.Dialog[1];
        LinearLayout box = sheetBox();
        sheetTitle(box, "📤  Exportar " + Backup.summary(data),
                "Para la TV: copialo, y en la TV andá a Ajustes → Recibir desde el celular");
        List<View> tiles = new ArrayList<View>();
        tiles.add(tile("📋", "Copiar", true, new Runnable() {
            @Override
            public void run() {
                d[0].dismiss();
                copyCode(text);
            }
        }));
        tiles.add(tile("📤", "Compartir", true, new Runnable() {
            @Override
            public void run() {
                d[0].dismiss();
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_SUBJECT, "TV Canales: favoritos y ajustes");
                i.putExtra(Intent.EXTRA_TEXT, text);
                try {
                    startActivity(Intent.createChooser(i, "Mandar favoritos y ajustes"));
                } catch (Exception e) {
                    copyCode(text);
                }
            }
        }));
        tiles.add(tile("✖️", "Cerrar", true, new Runnable() {
            @Override
            public void run() {
                d[0].dismiss();
            }
        }));
        tileGrid(box, tiles);
        d[0] = sheet(box, false);
        if (isTv) {
            tiles.get(0).requestFocus();
        }
    }

    private void copyCode(String text) {
        try {
            android.content.ClipboardManager cb = (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cb.setPrimaryClip(android.content.ClipData.newPlainText("TV Canales", text));
            toast("Código copiado: pegalo en un mensaje");
        } catch (Exception e) {
            toast("No se pudo copiar");
        }
    }

    private void importFromClipboard() {
        String text = null;
        try {
            android.content.ClipboardManager cb = (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            android.content.ClipData clip = cb.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0 && clip.getItemAt(0).getText() != null) {
                text = clip.getItemAt(0).getText().toString();
            }
        } catch (Exception e) {
            text = null;
        }
        Backup.Data data = Backup.decode(text);
        if (data == null) {
            toast("No hay un código de TV Canales copiado. Copiá todo el mensaje que exportaste");
            return;
        }
        confirmImport(data);
    }

    /** La TV atiende una página en la red de la casa mientras esta hoja está abierta. */
    private void receiveFromPhone() {
        final String ip = ImportServer.localIp();
        if (ip == null) {
            toast("Conectá este equipo al Wi-Fi (o al cable) de tu casa");
            return;
        }
        final android.app.Dialog[] d = new android.app.Dialog[1];
        final ImportServer srv = new ImportServer(new ImportServer.Listener() {
            @Override
            public boolean onCode(String text) {
                final Backup.Data data = Backup.decode(text);
                if (data == null) {
                    return false;
                }
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (d[0] != null) {
                            d[0].dismiss();
                        }
                        confirmImport(data);
                    }
                });
                return true;
            }
        });
        int port = srv.start();
        if (port < 0) {
            toast("No se pudo abrir la recepción. Probá de nuevo");
            return;
        }
        LinearLayout box = sheetBox();
        sheetTitle(box, "📲  Recibir desde el celular", "El celular tiene que estar en el mismo Wi-Fi que este equipo");
        TextView steps = new TextView(this);
        steps.setText("1. En el celular, en TV Canales: Ajustes → Exportar favoritos y ajustes → Copiar.\n"
                + "2. Abrí el navegador del celular y entrá a:\n\n      http://" + ip + ":" + port + "\n\n"
                + "3. Pegá el código, tocá Mandar a la TV y confirmá acá.");
        steps.setTextColor(Color.WHITE);
        steps.setTextSize(isTv ? 19 : 15);
        steps.setPadding(dp(4), dp(16), dp(4), dp(8));
        steps.setFocusable(isTv);
        box.addView(steps);
        d[0] = sheet(box, false, new Runnable() {
            @Override
            public void run() {
                srv.stop();
            }
        });
        log("Recibiendo favoritos en http://" + ip + ":" + port);
    }

    private void confirmImport(final Backup.Data data) {
        final android.app.Dialog[] d = new android.app.Dialog[1];
        LinearLayout box = sheetBox();
        sheetTitle(box, "📥  Importar " + Backup.summary(data),
                "Los favoritos y recientes se suman a los que ya hay. Los ajustes y el orden de las pestañas se reemplazan");
        View ok = row("✅", "Importar", null, null, new Runnable() {
            @Override
            public void run() {
                d[0].dismiss();
                applyImport(data);
            }
        });
        addRow(box, ok);
        addRow(box, row("✖️", "Cancelar", null, null, new Runnable() {
            @Override
            public void run() {
                d[0].dismiss();
            }
        }));
        d[0] = sheet(box, false);
        if (isTv) {
            ok.requestFocus();
        }
    }

    private void applyImport(Backup.Data in) {
        Backup.Data m = Backup.merge(in, Backup.fromPrefs(prefs.getAll()));
        SharedPreferences.Editor e = prefs.edit();
        e.putString("favs", Backup.joinKeys(m.favs));
        e.putString("recent", Backup.joinKeys(m.recent));
        if (m.tabOrder != null) {
            e.putString("tabOrder", m.tabOrder);
        }
        if (m.tab >= 0) {
            e.putInt("tab", m.tab);
        }
        for (Map.Entry<String, Boolean> f : m.flags.entrySet()) {
            e.putBoolean(f.getKey(), f.getValue());
        }
        e.commit();
        log("Importado: " + Backup.summary(in));
        toast("Listo: se importaron " + Backup.summary(in));
        recreate(); // se vuelve a armar todo con lo importado (fuentes, pestañas, favoritos)
    }

    private void onMenuChoice(int id) {
        switch (id) {
            case M_SEARCH:
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        openSearch();
                    }
                }, 150);
                break;
            case M_PIP:
                // se espera un instante a que se cierre el menú, si no la ventana flotante sale con el menú encima
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        enterFloating(true);
                    }
                }, 250);
                break;
            case M_PIP_AUTO:
                boolean on = !prefs.getBoolean("autoPip", false);
                prefs.edit().putBoolean("autoPip", on).apply();
                toast(on ? "Al salir de la app, el canal sigue en una ventana flotante"
                        : "Al salir de la app, el video se detiene");
                break;
            case M_CAST:
                if (casting) {
                    stopCasting();
                } else {
                    openCastDialog();
                }
                break;
            case M_SOURCES:
                openSources();
                break;
            case M_PREV:
                goPrevious();
                break;
            case M_SETTINGS:
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        openSettings();
                    }
                }, 150);
                break;
            case M_SLEEP:
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        pickSleep();
                    }
                }, 200);
                break;
            case M_HIDE_DEAD:
                boolean hide = !hideDead();
                prefs.edit().putBoolean("hideDead", hide).apply();
                setAll(fullChannels);
                toast(hide ? "Los canales sin señal no se muestran" : "Los canales sin señal se muestran (al final de la guía)");
                break;
            case M_RESUME:
                boolean res = !prefs.getBoolean("resumeLast", true);
                prefs.edit().putBoolean("resumeLast", res).apply();
                toast(res ? "Al abrir, sigue con el último canal que viste" : "Al abrir, empieza por el primer canal");
                break;
            case M_DIAG:
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        showDiag();
                    }
                }, 200);
                break;
            case M_SCHEDULE:
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        showSchedule();
                    }
                }, 200);
                break;
            case M_FAV:
                if (!channels.isEmpty()) {
                    toggleFavorite(channels.get(current));
                    showOsd(null, false);
                }
                break;
            case M_REFRESH:
                refreshPlaylist();
                break;
            case M_HIDE_CHANNEL:
                lastHiddenKey = null; // desde el menú siempre oculta (no deshace)
                if (!channels.isEmpty()) {
                    hideChannel(channels.get(current));
                }
                break;
            case M_RETRY_DEAD:
                forgetDeadChannels();
                break;
            default:
                break;
        }
    }

    /** Baja la lista de nuevo sin cambiar de canal. */
    private void refreshPlaylist() {
        toast("Actualizando la lista de canales…");
        epgForceNext = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String text = download(PLAYLIST_URL);
                    List<M3u.Channel> fresh = M3u.parse(text);
                    if (fresh.isEmpty()) {
                        throw new IOException("lista vacía");
                    }
                    writeCache(text);
                    final ChannelOrder.Result r = ChannelOrder.arrange(fresh);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            applyRefreshed(r);
                        }
                    });
                } catch (Exception e) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            toast("No se pudo actualizar la lista. ¿Hay internet?");
                        }
                    });
                }
            }
        }).start();
    }

    private void applyRefreshed(ChannelOrder.Result r) {
        baseChannels = r.channels;
        setAll(Sources.unify(r.channels));
        toast("Lista principal actualizada: " + r.channels.size() + " canales. Bajando las demás…");
        handler.postDelayed(scanTask, 1000);
        announceExtras = true;
        loadExtras(true);
    }

    /** Los canales marcados "sin señal" se olvidan, para que se prueben de nuevo. */
    private void forgetDeadChannels() {
        int n = 0;
        for (int i = 0; i < allChannels.size(); i++) {
            boolean any = false;
            for (M3u.Channel v : variants(allChannels.get(i))) {
                if (probe.state(v.url) == StreamProbe.DEAD) {
                    probe.forget(v.url);
                    any = true;
                }
            }
            if (any) {
                n++;
            }
        }
        toast(n == 0 ? "No hay canales marcados sin señal" : "Se van a volver a probar " + n + " canales");
        remoteDead = new java.util.HashSet<String>();
        if (n > 0) {
            setAll(fullChannels); // vuelven a aparecer
        }
        if (n > 0) {
            handler.postDelayed(scanTask, 500);
        }
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    // ------------------------------------------------------------------ ventana flotante (picture-in-picture)

    private boolean pipSupported() {
        return Build.VERSION.SDK_INT >= 26 && getPackageManager().hasSystemFeature("android.software.picture_in_picture");
    }

    /** Pasa el video a una ventana flotante que queda arriba de las otras apps. */
    private boolean enterFloating(boolean verbose) {
        if (!pipSupported()) {
            if (verbose) {
                toast("Este Android no tiene ventana flotante (hace falta Android 8 o más)");
            }
            return false;
        }
        if (casting) {
            if (verbose) {
                toast("Mientras transmitís no hay video en el celular");
            }
            return false;
        }
        if (channels.isEmpty() || !started) {
            if (verbose) {
                toast("Esperá a que cargue el canal");
            }
            return false;
        }
        pipRequested = true;
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!inPip) {
                    pipRequested = false; // no llegó a abrirse: que vuelva a liberarse el video al salir
                }
            }
        }, 2500);
        try {
            Class<?> paramsClass = Class.forName("android.app.PictureInPictureParams");
            Method enter = Activity.class.getMethod("enterPictureInPictureMode", paramsClass);
            Object ok = enter.invoke(this, buildPipParams());
            if (Boolean.FALSE.equals(ok)) {
                pipRequested = false;
                if (verbose) {
                    toast("No se pudo abrir la ventana flotante");
                }
                return false;
            }
            return true;
        } catch (Exception e) {
            pipRequested = false;
            if (verbose) {
                toast("No se pudo abrir la ventana flotante en este equipo");
            }
            return false;
        }
    }

    private Object buildPipParams() throws Exception {
        Class<?> builderClass = Class.forName("android.app.PictureInPictureParams$Builder");
        Object b = builderClass.getConstructor().newInstance();
        int w = videoW > 0 ? videoW : 16;
        int h = videoH > 0 ? videoH : 9;
        float ratio = (float) w / h;
        if (ratio > 2.3f) {
            w = 23;
            h = 10;
        } else if (ratio < 0.43f) {
            w = 10;
            h = 23;
        }
        builderClass.getMethod("setAspectRatio", android.util.Rational.class).invoke(b, new android.util.Rational(w, h));
        List<Object> actions = pipActions();
        if (actions != null) {
            builderClass.getMethod("setActions", List.class).invoke(b, actions);
        }
        return builderClass.getMethod("build").invoke(b);
    }

    /** Botones "canal anterior / siguiente" en la ventana flotante. */
    private List<Object> pipActions() {
        try {
            Class<?> actionClass = Class.forName("android.app.RemoteAction");
            Constructor<?> ctor = actionClass.getConstructor(
                    Icon.class, CharSequence.class, CharSequence.class, PendingIntent.class);
            List<Object> list = new ArrayList<Object>();
            list.add(ctor.newInstance(pipIcon("ic_prev"), "Canal anterior", "Canal anterior",
                    pipIntent(ACTION_PIP_PREV, 10)));
            list.add(ctor.newInstance(pipIcon("ic_next"), "Canal siguiente", "Canal siguiente",
                    pipIntent(ACTION_PIP_NEXT, 11)));
            return list;
        } catch (Exception e) {
            return null; // sin botones, pero la ventana funciona igual
        }
    }

    private Icon pipIcon(String name) {
        int res = getResources().getIdentifier(name, "drawable", getPackageName());
        if (res == 0) {
            throw new IllegalStateException("falta " + name);
        }
        return Icon.createWithResource(this, res);
    }

    private PendingIntent pipIntent(String action, int code) {
        Intent i = new Intent(action).setPackage(getPackageName());
        return PendingIntent.getBroadcast(this, code, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void registerPipReceiver() {
        pipReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String a = intent == null ? null : intent.getAction();
                if (ACTION_PIP_PREV.equals(a)) {
                    changeChannel(-1);
                } else if (ACTION_PIP_NEXT.equals(a)) {
                    changeChannel(1);
                }
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(ACTION_PIP_PREV);
        f.addAction(ACTION_PIP_NEXT);
        try {
            registerReceiver(pipReceiver, f);
        } catch (Exception e) {
            pipReceiver = null;
        }
    }

    // El sistema llama a estos dos según la versión de Android (a propósito sin @Override: el SDK 23 no los conoce)
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, Configuration newConfig) {
        setPip(isInPictureInPictureMode);
    }

    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode) {
        setPip(isInPictureInPictureMode);
    }

    private void setPip(boolean on) {
        if (inPip == on) {
            return;
        }
        inPip = on;
        if (on && tsBar != null) {
            tsBar.setVisibility(View.GONE);
        }
        pipRequested = false;
        if (!isTv) {
            menuIcon.setVisibility(on ? View.GONE : View.VISIBLE);
            searchIcon.setVisibility(on ? View.GONE : View.VISIBLE);
        }
        if (on) {
            osdCard.setVisibility(View.GONE);
            releasePre(); // en la ventana flotante no se precarga nada
        } else {
            applyImmersive();
        }
    }

    // ------------------------------------------------------------------ Chromecast

    private void openCastDialog() {
        final List<CastDiscovery.Device> found = new ArrayList<CastDiscovery.Device>();
        LinearLayout box = sheetBox();
        castSearchSub = sheetTitle(box, "📡  Chromecast / TV", "Buscando TVs y Chromecasts en tu Wi-Fi…");
        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        box.addView(list);
        fillCastList(list, found);
        castDialog = sheet(box, false, new Runnable() {
            @Override
            public void run() {
                handler.removeCallbacks(noDevicesHint);
                stopDiscovery();
                castDialog = null;
                castSearchSub = null;
            }
        });
        if (isTv && list.getChildCount() > 0) {
            list.getChildAt(0).requestFocus();
        }
        discovery = new CastDiscovery(this, new CastDiscovery.Listener() {
            @Override
            public void onDevices(List<CastDiscovery.Device> devices) {
                found.clear();
                found.addAll(devices);
                if (castDialog == null) {
                    return;
                }
                boolean hadFocus = list.hasFocus();
                fillCastList(list, found);
                if (isTv && hadFocus && list.getChildCount() > 0) {
                    list.getChildAt(0).requestFocus(); // la fila con foco se rehízo: el foco vuelve arriba
                }
                if (!devices.isEmpty()) {
                    handler.removeCallbacks(noDevicesHint);
                    if (castSearchSub != null) {
                        castSearchSub.setText("Elegí dónde ver");
                    }
                }
            }
        });
        discovery.start();
        handler.postDelayed(noDevicesHint, 8000);
    }

    /** Las TVs y Chromecasts encontrados y, al final, escribir la IP a mano. */
    private void fillCastList(LinearLayout list, List<CastDiscovery.Device> devices) {
        list.removeAllViews();
        for (int i = 0; i < devices.size(); i++) {
            final CastDiscovery.Device dev = devices.get(i);
            addRow(list, row(dev.dlna ? "📺" : "📡", dev.name, (dev.dlna ? "TV (DLNA)" : "Chromecast") + " · " + dev.host, null,
                    new Runnable() {
                        @Override
                        public void run() {
                            if (castDialog != null) {
                                castDialog.dismiss();
                            }
                            if (dev.dlna) {
                                connectDlna(dev);
                            } else {
                                connectCast(dev.name, dev.host, dev.port);
                            }
                        }
                    }));
        }
        addRow(list, row("⌨️", "Escribir la dirección IP…", "Solo Chromecast", null, new Runnable() {
            @Override
            public void run() {
                if (castDialog != null) {
                    castDialog.dismiss();
                }
                askManualIp();
            }
        }));
    }

    private final Runnable noDevicesHint = new Runnable() {
        @Override
        public void run() {
            if (castSearchSub != null && discovery != null) {
                castSearchSub.setText("No aparece ninguna TV. ¿Mismo Wi-Fi y TV prendida? Probá con la IP (solo Chromecast) ↓");
            }
        }
    };

    private void stopDiscovery() {
        if (discovery != null) {
            discovery.stop();
            discovery = null;
        }
    }

    private void askManualIp() {
        final android.app.Dialog[] d = new android.app.Dialog[1];
        LinearLayout box = sheetBox();
        sheetTitle(box, "⌨️  Dirección IP del Chromecast", "Tiene que estar en el mismo Wi-Fi que este equipo");
        final EditText input = new EditText(this);
        input.setHint("192.168.0.50");
        input.setText(prefs.getString("castIp", ""));
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_GO);
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(Color.argb(110, 255, 255, 255));
        input.setTextSize(isTv ? 20 : 17);
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
        input.setBackground(pressable(TILE, 14));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = dp(16);
        ilp.bottomMargin = dp(12);
        box.addView(input, ilp);
        final Runnable go = new Runnable() {
            @Override
            public void run() {
                String ip = input.getText().toString().trim();
                if (ip.length() == 0) {
                    toast("Escribí la dirección IP");
                    return;
                }
                d[0].dismiss();
                prefs.edit().putString("castIp", ip).apply();
                connectCast("Chromecast", ip, 8009);
            }
        };
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                go.run();
                return true;
            }
        });
        addRow(box, row("🔌", "Conectar", null, null, go));
        d[0] = sheet(box, false);
        android.view.Window w = d[0].getWindow();
        if (w != null) { // que el teclado empuje la hoja hacia arriba en vez de taparla
            w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        input.requestFocus();
        input.setSelection(input.getText().length());
    }

    private void connectCast(String name, String host, int port) {
        if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("askedNotif", false)
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putBoolean("askedNotif", true).apply();
            requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 1);
        }
        setLoading(true);
        showOsd("Conectando con " + name + "…", true);
        cast.setListener(castListener);
        cast.connect(host, port, name);
    }

    private void connectDlna(CastDiscovery.Device d) {
        if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("askedNotif", false)
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putBoolean("askedNotif", true).apply();
            requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 1);
        }
        setLoading(true);
        showOsd("Conectando con " + d.name + "…", true);
        cast.setListener(castListener);
        cast.connectDlna(d.name, d.avUrl, d.avType, d.rcUrl, d.rcType);
    }

    private void stopCasting() {
        if (cast.isConnected()) {
            cast.stop(); // avisa por castListener.onClosed
        } else {
            onCastClosed(null);
        }
    }

    private void onCastReady(String deviceName) {
        log("Transmitiendo a " + deviceName);
        casting = true;
        castFailStreak = 0;
        castLoadedUrl = null;
        CastService.start(this, deviceName);
        castTitle.setText("Transmitiendo a " + deviceName);
        castSub.setText(channels.isEmpty() ? "" : channelLabel());
        castPanel.setVisibility(View.VISIBLE);
        releasePre();
        stopPlayback(); // el celular deja de reproducir: el sonido sale por la TV / Chromecast
        started = false;
        if (resumed && !channels.isEmpty()) {
            go(current); // vuelve a pasar por la verificación y manda el canal actual
        }
    }

    /** Manda el canal actual al Chromecast (el celular lo baja y se lo reenvía). */
    private void castChannel(int my) {
        if (my != token || channels.isEmpty()) {
            return;
        }
        M3u.Channel ch = channels.get(current);
        M3u.Channel c = playing != null && playingFor == ch ? playing : ch;
        castSub.setText(channelLabel());
        if (c.url.equals(castLoadedUrl)) { // ya lo está mostrando (por ejemplo al volver a abrir la app)
            setLoading(false);
            showOsd(null, false);
            return;
        }
        castLoadedUrl = c.url;
        rendered = false;
        setLoading(true);
        showOsd("Enviando a " + cast.deviceName() + "…", true);
        // Un canal de streaming se manda como la lista HLS ya averiguada, no como la página de YouTube o Twitch
        String castUrl = Streaming.isLivePage(c.url) && probe.playUrl(c.url) != null ? probe.playUrl(c.url) : c.url;
        if (!cast.play(castUrl, c.headers, c.name)) {
            onCastClosed("No se pudo enviar el canal a " + cast.deviceName());
            return;
        }
        handler.removeCallbacks(castLoadTimeoutTask);
        handler.postDelayed(castLoadTimeoutTask, CAST_LOAD_TIMEOUT_MS);
    }

    private void onCastPlaying() {
        if (!casting) {
            return;
        }
        handler.removeCallbacks(castLoadTimeoutTask);
        castFailStreak = 0;
        skipChain = 0;
        rendered = true;
        if (!channels.isEmpty()) {
            addRecent(channels.get(current));
        }
        setLoading(false);
        hideStatus();
        statusRetry = false;
        showOsd(null, false);
    }

    private void onCastLoadFailed(String why) {
        if (!casting) {
            return;
        }
        handler.removeCallbacks(castLoadTimeoutTask);
        castLoadedUrl = null;
        castFailStreak++;
        if (castFailStreak <= MAX_CAST_FAILS) {
            showOsd("La TV / Chromecast no pudo con este canal, probando el siguiente…", true);
            go(current + direction);
        } else {
            setLoading(false);
            statusRetry = true;
            showStatus("La TV / Chromecast no pudo reproducir varios canales seguidos.\n"
                    + "Puede que no acepte esas señales. " + tapOrOk() + " para reintentar.");
        }
    }

    private void onCastClosed(String reason) {
        log("Transmisión terminada" + (reason != null ? ": " + reason : ""));
        handler.removeCallbacks(castLoadTimeoutTask);
        boolean was = casting;
        casting = false;
        castLoadedUrl = null;
        castPanel.setVisibility(View.GONE);
        CastService.stop(this);
        setLoading(false);
        if (reason != null) {
            toast(reason);
        }
        if (was) { // vuelve a verse en el celular
            started = false;
            maybeStart();
        } else {
            showOsd(null, false);
        }
    }

    // ------------------------------------------------------------------ carteles en pantalla

    private String channelLabel() {
        return (current + 1) + "/" + channels.size() + "  " + channels.get(current).name;
    }

    /** Muestra la ficha del canal actual (y un aviso [extra], si hay). */
    private void showOsd(String extra, boolean sticky) {
        tsShowBar();
        showOsdCard(extra, sticky);
    }

    private void showOsdCard(String extra, boolean sticky) {
        if (channels.isEmpty()) {
            if (extra == null) {
                return;
            }
            osd.setText(extra);
            osdInfo.setVisibility(View.GONE);
            osdNow.setVisibility(View.GONE);
            osdExtra.setVisibility(View.GONE);
            osdLogo.setVisibility(View.GONE);
        } else {
            M3u.Channel c = channels.get(current);
            M3u.Channel v = playing != null && playingFor == c ? playing : c;
            osd.setText((current + 1) + "  " + (isFavorite(c) ? "★ " : "") + c.name);
            StringBuilder info = new StringBuilder(Tabs.NAMES[activeTab] + " " + (current + 1) + "/" + channels.size());
            if (c.country.length() > 0) {
                info.append(" · ").append(Labels.country(c.country));
            }
            String cats = c.categories.trim();
            String section = activeTab == Tabs.ARGENTINA ? Grilla.sectionOf(c) : null;
            if (section != null) { // en la grilla, la sección (Aire, Noticias…) dice más que la categoría de la lista
                info.append(" · ").append(section);
            } else if (cats.length() > 0 && !cats.equalsIgnoreCase("undefined")) {
                info.append(" · ").append(Labels.category(cats.split(";")[0]));
            }
            info.append(" · ").append(v.source.length() > 0 ? v.source : Sources.BASE_LABEL);
            int q = rendered && !casting && videoH > 0 ? videoH : ChannelOrder.resolutionOf(v.name);
            if (q > 0) {
                info.append(" · ").append(q).append("p");
            }
            if (c.alts.size() > 0) {
                info.append(" · ").append(c.alts.size() + 1).append(" señales");
            }
            osdInfo.setText(info.toString());
            osdInfo.setVisibility(View.VISIBLE);
            String line = nowLine(c);
            osdNow.setText(line == null ? "" : line);
            osdNow.setVisibility(line == null ? View.GONE : View.VISIBLE);
            osdExtra.setText(extra == null ? "" : extra);
            osdExtra.setVisibility(extra == null ? View.GONE : View.VISIBLE);
            if (c.logo.length() > 0) {
                osdLogo.setVisibility(View.VISIBLE);
                if (!c.logo.equals(osdLogo.getTag())) {
                    logos.load(c.logo, osdLogo);
                }
            } else {
                osdLogo.setVisibility(View.GONE);
            }
        }
        osdCard.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideOsd);
        if (!sticky) {
            handler.postDelayed(hideOsd, OSD_MS);
        }
    }

    private void setLoading(boolean on) {
        spinner.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    private void showStatus(String text) {
        status.setText(text);
        status.setVisibility(View.VISIBLE);
    }

    private void hideStatus() {
        status.setVisibility(View.GONE);
    }

    private String tapOrOk() {
        return isTv ? "Apretá OK" : "Tocá la pantalla";
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
