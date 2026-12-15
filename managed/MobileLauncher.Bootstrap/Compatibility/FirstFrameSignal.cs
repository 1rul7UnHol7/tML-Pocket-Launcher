using System.Diagnostics;
using System.Reflection;
using MobileLauncher.Bootstrap.Platform;

namespace MobileLauncher.Bootstrap.Compatibility;

/// <summary>
/// Keep the launcher startup surface up through Terraria's splash and tModLoader's mod load,
/// hand off live progress to ModLoadUiSyncPatch once the renderer is ready, and dismiss cleanly
/// on the finished menu or immediately on an error screen.
/// </summary>
public sealed class FirstFrameSignal(Action notify)
{
    private const BindingFlags StaticFlags = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static;
    private const BindingFlags InstanceFlags = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Instance;
    private const int RequiredReadyFrames = 2;
    private const long ProgressReportIntervalMs = 150;
    private const string RendererReadyTitle = "__renderer_ready__";
    private const string StatusInitializingTerraria = "tml-pocket:status:initializing-terraria";
    private const string StatusModsFinishing = "tml-pocket:status:mods-finishing";

    private static int _holdStartup;

    public static bool IsStartupHeld => Volatile.Read(ref _holdStartup) != 0;

    public static void SetStartupHold(bool active) => Volatile.Write(ref _holdStartup, active ? 1 : 0);

    private readonly IAndroidBridge? _bridge = notify.Target as IAndroidBridge;
    private int _signaled;
    private int _rendererReadySignaled;
    private bool _reflectionInitialized;
    private bool _reflectionAvailable;
    private FieldInfo? _mainInstanceField;
    private FieldInfo? _showSplashField;
    private FieldInfo? _splashCounterField;
    private FieldInfo? _quickSplashField;
    private FieldInfo? _menuModeField;
    private FieldInfo? _gameMenuField;
    private FieldInfo? _menuUiField;
    private PropertyInfo? _currentStateProp;
    private FieldInfo? _loadModsField;
    private int _loadModsId = 10002;
    private int _errorMessageId = 10005;

    private int _rendererReadyFrames;
    private int _readyFrames;
    private int _fallbackFrames;
    private bool _inSplash;
    private int _highestPercent = 35;
    private string _lastDetail = string.Empty;
    private long _lastReportTicks;

    public object? AfterPresent(Func<object?> present)
    {
        var result = present();
        if (Volatile.Read(ref _signaled) != 0)
        {
            return result;
        }

        SignalRendererReadyIfNeeded();

        if (!IsReadyToDismiss(out bool immediateDismiss))
        {
            _readyFrames = 0;
            ReportSplashProgressThrottled();
            return result;
        }

        _readyFrames++;
        if (!immediateDismiss && _readyFrames < RequiredReadyFrames)
        {
            return result;
        }

        if (Interlocked.CompareExchange(ref _signaled, 1, 0) == 0)
        {
            try
            {
                if (!immediateDismiss)
                    ReportStatus("Ready", StatusModsFinishing, 100);
                notify();
            }
            catch (Exception error)
            {
                Volatile.Write(ref _signaled, 0);
                Console.Error.WriteLine($"[Startup] First frame notification failed: {error.Message}");
            }
        }

        return result;
    }

    private void EnsureReflection()
    {
        if (_reflectionInitialized) return;
        _reflectionInitialized = true;
        try
        {
            var gameAssembly = AppDomain.CurrentDomain.GetAssemblies()
                .FirstOrDefault(a => string.Equals(a.GetName().Name, "tModLoader", StringComparison.OrdinalIgnoreCase));
            var mainType = gameAssembly?.GetType("Terraria.Main", throwOnError: false);
            var interfaceType = gameAssembly?.GetType("Terraria.ModLoader.UI.Interface", throwOnError: false);
            if (mainType is null)
            {
                _reflectionAvailable = false;
                return;
            }

            _mainInstanceField = mainType.GetField("instance", StaticFlags);
            _showSplashField = mainType.GetField("showSplash", StaticFlags);
            _splashCounterField = mainType.GetField("splashCounter", InstanceFlags);
            _quickSplashField = mainType.GetField("quickSplash", InstanceFlags);
            _menuModeField = mainType.GetField("menuMode", StaticFlags);
            _gameMenuField = mainType.GetField("gameMenu", StaticFlags);
            _menuUiField = mainType.GetField("MenuUI", StaticFlags);
            _currentStateProp = _menuUiField?.FieldType.GetProperty("CurrentState", InstanceFlags);
            _loadModsField = interfaceType?.GetField("loadMods", StaticFlags);

            if (interfaceType?.GetField("loadModsID", StaticFlags)?.GetValue(null) is int loadId)
                _loadModsId = loadId;
            if (interfaceType?.GetField("errorMessageID", StaticFlags)?.GetValue(null) is int errId)
                _errorMessageId = errId;

            _reflectionAvailable = _showSplashField is not null && _menuModeField is not null;
        }
        catch (Exception error)
        {
            Console.WriteLine($"[Startup] Reflection probe unavailable; falling back to first-frame dismissal: {error.Message}");
            _reflectionAvailable = false;
        }
    }

    private void SignalRendererReadyIfNeeded()
    {
        if (Volatile.Read(ref _rendererReadySignaled) != 0) return;
        if (++_rendererReadyFrames < RequiredReadyFrames) return;
        // Two successful presents already prove the Vulkan/GLES driver initialized cleanly,
        // so clear Turnip's launch-pending marker and activate CPU/GPU boost before splash/mod load.
        if (Interlocked.CompareExchange(ref _rendererReadySignaled, 1, 0) == 0)
        {
            try { _bridge?.SetStartupStatus(RendererReadyTitle, string.Empty, -1); } catch { }
        }
    }

    private bool IsReadyToDismiss(out bool immediateDismiss)
    {
        immediateDismiss = false;
        EnsureReflection();
        if (!_reflectionAvailable)
        {
            return ++_fallbackFrames >= RequiredReadyFrames;
        }

        try
        {
            bool showSplash = _showSplashField?.GetValue(null) is true;
            _inSplash = showSplash;
            if (showSplash)
            {
                return false;
            }

            bool gameMenu = _gameMenuField?.GetValue(null) is not false;
            if (!gameMenu) return true;

            int menuMode = _menuModeField?.GetValue(null) is int mode ? mode : 0;
            // Dismiss immediately if an error screen popped up so the user is never blocked.
            if (menuMode == _errorMessageId)
            {
                immediateDismiss = true;
                return true;
            }

            if (menuMode == _loadModsId)
                return false;

            // Keep the synced launcher loading screen up while UILoadMods is the active MenuUI state.
            if (_menuUiField is not null && _currentStateProp is not null && _loadModsField is not null)
            {
                var menuUi = _menuUiField.GetValue(null);
                var currentState = menuUi is not null ? _currentStateProp.GetValue(menuUi) : null;
                var loadMods = _loadModsField.GetValue(null);
                if (currentState is not null && ReferenceEquals(currentState, loadMods))
                    return false;
            }

            if (Volatile.Read(ref _holdStartup) != 0)
                return false;

            return true;
        }
        catch
        {
            return ++_fallbackFrames >= RequiredReadyFrames;
        }
    }

    private void ReportSplashProgressThrottled()
    {
        if (_bridge is null || !_reflectionAvailable) return;
        // Once splash finishes (mod loading phase), ModLoadUiSyncPatch owns status updates.
        if (!_inSplash) return;
        long now = Stopwatch.GetTimestamp();
        if (_lastReportTicks != 0 &&
            (now - _lastReportTicks) * 1000L / Stopwatch.Frequency < ProgressReportIntervalMs)
        {
            return;
        }

        _lastReportTicks = now;
        try
        {
            int percent = 35;
            var mainInstance = _mainInstanceField?.GetValue(null);
            if (mainInstance is not null && _splashCounterField?.GetValue(mainInstance) is int counter)
            {
                bool quickSplash = _quickSplashField?.GetValue(mainInstance) is true;
                float target = quickSplash ? 200f : 680f;
                float fraction = Math.Clamp(counter / target, 0f, 1f);
                percent = 35 + (int)MathF.Round(fraction * 9f);
            }

            ReportStatus("Loading", StatusInitializingTerraria, Math.Clamp(percent, 35, 44));
        }
        catch
        {
            ReportStatus("Loading", StatusInitializingTerraria, 37);
        }
    }

    private void ReportStatus(string title, string detail, int percent)
    {
        if (_bridge is null) return;
        int monotonic = percent >= 100 ? 100 : Math.Max(_highestPercent, percent);
        if (monotonic == _highestPercent && detail == _lastDetail) return;
        _highestPercent = monotonic;
        _lastDetail = detail;
        try
        {
            _bridge.SetStartupStatus(title, detail, monotonic);
        }
        catch
        {
            // Startup status updates are best-effort.
        }
    }
}
