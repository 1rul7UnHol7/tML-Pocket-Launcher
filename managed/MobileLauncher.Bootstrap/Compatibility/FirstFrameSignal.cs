using System.Diagnostics;
using System.Reflection;
using MobileLauncher.Bootstrap.Platform;

namespace MobileLauncher.Bootstrap.Compatibility;

/// <summary>
/// Keep the launcher startup surface up through tModLoader's mod load, mirror its progress text,
/// and dismiss the surface once the finished menu or game has rendered its first frames.
/// </summary>
public sealed class FirstFrameSignal(Action notify)
{
    private const BindingFlags StaticFlags = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static;
    private const BindingFlags InstanceFlags = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Instance;
    private const int RequiredReadyFrames = 2;
    private const long ProgressReportIntervalMs = 150;
    private const string StatusInitializingTerraria = "tml-pocket:status:initializing-terraria";
    private const string StatusModsLoading = "tml-pocket:status:mods-loading";
    private const string StatusModsConfiguring = "tml-pocket:status:mods-configuring";
    private const string StatusModsFinishing = "tml-pocket:status:mods-finishing";

    private readonly IAndroidBridge? _bridge = notify.Target as IAndroidBridge;
    private int _signaled;
    private bool _reflectionInitialized;
    private bool _reflectionAvailable;
    private FieldInfo? _mainInstanceField;
    private FieldInfo? _showSplashField;
    private FieldInfo? _splashCounterField;
    private FieldInfo? _quickSplashField;
    private FieldInfo? _menuModeField;
    private FieldInfo? _gameMenuField;
    private FieldInfo? _modLoaderIsLoadingField;
    private PropertyInfo? _modLoaderIsLoadingProperty;
    private Type? _mainType;
    private Type? _loadModsUiType;
    private int _loadModsId = 10002;
    private IDisposable? _progressTextHook;

    private int _readyFrames;
    private int _fallbackFrames;
    private volatile bool _modsLoadingObserved;
    private volatile bool _hasModProgressText;
    private int _highestPercent = 76;
    private string _lastDetail = string.Empty;
    private string _pendingModProgress = string.Empty;
    private long _lastModProgressTicks;
    private long _lastReportTicks;

    public object? AfterPresent(Func<object?> present)
    {
        var result = present();
        if (Volatile.Read(ref _signaled) != 0) return result;

        if (!IsReadyToDismiss())
        {
            _readyFrames = 0;
            FlushModProgress();
            if (!_modsLoadingObserved) ReportSplashProgressThrottled();
            return result;
        }

        _readyFrames++;
        if (_readyFrames < RequiredReadyFrames)
        {
            return result;
        }

        if (Interlocked.CompareExchange(ref _signaled, 1, 0) == 0)
        {
            try
            {
                ReportStatus("Ready", _modsLoadingObserved ? StatusModsFinishing : StatusModsLoading, 100);
                DisposeProgressTextHook();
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

            _mainType = mainType;
            _loadModsUiType = gameAssembly?.GetType("Terraria.ModLoader.UI.UILoadMods", throwOnError: false);
            _mainInstanceField = mainType.GetField("instance", StaticFlags);
            _showSplashField = mainType.GetField("showSplash", StaticFlags);
            _splashCounterField = mainType.GetField("splashCounter", InstanceFlags);
            _quickSplashField = mainType.GetField("quickSplash", InstanceFlags);
            _menuModeField = mainType.GetField("menuMode", StaticFlags);
            _gameMenuField = mainType.GetField("gameMenu", StaticFlags);
            var modLoaderType = gameAssembly?.GetType("Terraria.ModLoader.ModLoader", throwOnError: false);
            _modLoaderIsLoadingField = modLoaderType?.GetField("isLoading", StaticFlags);
            _modLoaderIsLoadingProperty = modLoaderType?.GetProperty("IsLoading", StaticFlags);

            if (interfaceType?.GetField("loadModsID", StaticFlags)?.GetValue(null) is int loadId)
                _loadModsId = loadId;

            InstallModProgressHook(_loadModsUiType);
            _reflectionAvailable = _showSplashField is not null && _menuModeField is not null;
        }
        catch (Exception error)
        {
            Console.WriteLine($"[Startup] Reflection probe unavailable; falling back to first-frame dismissal: {error.Message}");
            _reflectionAvailable = false;
        }
    }

    private bool IsReadyToDismiss()
    {
        EnsureReflection();
        if (!_reflectionAvailable)
        {
            int menuMode = _menuModeField?.GetValue(null) is int mode ? mode : 0;
            if (IsModLoadingMenuActive(menuMode))
            {
                _modsLoadingObserved = true;
                if (!_hasModProgressText) ReportStatus("Loading", StatusModsLoading, 97);
                return false;
            }
            return ++_fallbackFrames >= RequiredReadyFrames;
        }

        try
        {
            bool showSplash = _showSplashField?.GetValue(null) is true;
            if (showSplash) return false;

            int menuMode = _menuModeField?.GetValue(null) is int mode ? mode : 0;
            if (IsModLoadingMenuActive(menuMode))
            {
                _modsLoadingObserved = true;
                if (!_hasModProgressText)
                    ReportStatus("Loading", StatusModsLoading, 97);
                return false;
            }

            bool gameMenu = _gameMenuField?.GetValue(null) is not false;
            if (!gameMenu) return true;

            // Once the game leaves UILoadMods, keep the launcher visible for the brief
            // final setup handoff, then reveal the finished menu.
            if (_modsLoadingObserved)
            {
                ReportStatus("Loading", StatusModsFinishing, 99);
                return true;
            }

            // Wait one tick past the initial transition menuMode so tModLoader can activate UILoadMods.
            return menuMode != _loadModsId;
        }
        catch
        {
            return ++_fallbackFrames >= RequiredReadyFrames;
        }
    }

    private bool IsModLoadingMenuActive(int menuMode)
    {
        if (menuMode == _loadModsId || menuMode == 888) return true;
        try
        {
            if (_modLoaderIsLoadingField?.GetValue(null) is true || _modLoaderIsLoadingProperty?.GetValue(null) is true)
                return true;
        }
        catch
        {
            // Continue with menu-state detection when this tModLoader build changes its loading flag.
        }
        if (_mainType is null) return false;

        try
        {
            object? menuUi = ReadMember(_mainType, null, "MenuUI", StaticFlags);
            object? currentState = menuUi is null ? null : ReadMember(menuUi.GetType(), menuUi, "CurrentState", InstanceFlags);
            if (currentState is null) return false;
            if (_loadModsUiType?.IsInstanceOfType(currentState) == true) return true;
            return currentState.GetType().Name.Contains("LoadMods", StringComparison.OrdinalIgnoreCase);
        }
        catch
        {
            return false;
        }
    }

    private static object? ReadMember(Type type, object? instance, string name, BindingFlags flags)
    {
        var property = type.GetProperty(name, flags);
        if (property?.GetMethod is not null) return property.GetValue(property.GetMethod.IsStatic ? null : instance);
        var field = type.GetField(name, flags);
        return field?.GetValue(field.IsStatic ? null : instance);
    }

    private void InstallModProgressHook(Type? loadModsType)
    {
        if (_bridge is null || loadModsType is null) return;
        try
        {
            var candidates = loadModsType.GetMethods(StaticFlags | InstanceFlags)
                .Where(candidate => candidate.Name.Equals("SetProgressText", StringComparison.Ordinal))
                .ToArray();
            var method = candidates.FirstOrDefault(candidate =>
                    candidate.GetParameters().FirstOrDefault()?.ParameterType == typeof(string))
                ?? candidates.FirstOrDefault(candidate =>
                    candidate.GetParameters().Any(parameter => parameter.ParameterType == typeof(string)));
            if (method is null)
            {
                Console.WriteLine("[Startup] UILoadMods progress text hook unavailable; using phase labels.");
                return;
            }

            int textArgument = method.GetParameters().TakeWhile(parameter => parameter.ParameterType != typeof(string)).Count();
            if (!method.IsStatic) textArgument++;
            _progressTextHook = new RuntimeMethodHook(method, (arguments, next) =>
            {
                var result = next();
                if (textArgument < arguments.Length && arguments[textArgument] is string text && !string.IsNullOrWhiteSpace(text))
                {
                    _modsLoadingObserved = true;
                    _hasModProgressText = true;
                    Interlocked.Exchange(ref _pendingModProgress, text.Trim());
                }
                return result;
            });
        }
        catch (Exception error)
        {
            Console.WriteLine($"[Startup] UILoadMods progress text hook unavailable: {error.Message}");
        }
    }

    private void FlushModProgress()
    {
        if (_bridge is null || string.IsNullOrWhiteSpace(Volatile.Read(ref _pendingModProgress))) return;
        long now = Stopwatch.GetTimestamp();
        if (_lastModProgressTicks != 0 &&
            (now - _lastModProgressTicks) * 1000L / Stopwatch.Frequency < ProgressReportIntervalMs)
        {
            return;
        }

        var text = Interlocked.Exchange(ref _pendingModProgress, string.Empty);
        if (string.IsNullOrWhiteSpace(text)) return;
        _lastModProgressTicks = now;

        string token = StatusModsLoading;
        int percent = 97;
        if (text.Contains("configur", StringComparison.OrdinalIgnoreCase) ||
            text.Contains("setting up", StringComparison.OrdinalIgnoreCase))
        {
            token = StatusModsConfiguring;
            percent = 98;
        }
        else if (text.Contains("finaliz", StringComparison.OrdinalIgnoreCase) ||
            text.Contains("finishing", StringComparison.OrdinalIgnoreCase))
        {
            token = StatusModsFinishing;
            percent = 99;
        }

        ReportStatus("Loading", token + "\n" + text, percent);
    }

    private void ReportSplashProgressThrottled()
    {
        if (_bridge is null || !_reflectionAvailable) return;
        long now = Stopwatch.GetTimestamp();
        if (_lastReportTicks != 0 &&
            (now - _lastReportTicks) * 1000L / Stopwatch.Frequency < ProgressReportIntervalMs)
        {
            return;
        }

        _lastReportTicks = now;
        try
        {
            int percent = 78;
            var mainInstance = _mainInstanceField?.GetValue(null);
            if (mainInstance is not null && _splashCounterField?.GetValue(mainInstance) is int counter)
            {
                bool quickSplash = _quickSplashField?.GetValue(mainInstance) is true;
                float target = quickSplash ? 200f : 680f;
                float fraction = Math.Clamp(counter / target, 0f, 1f);
                percent = 78 + (int)MathF.Round(fraction * 18f);
            }

            ReportStatus("Loading", StatusInitializingTerraria, Math.Clamp(percent, 78, 96));
        }
        catch
        {
            ReportStatus("Loading", StatusInitializingTerraria, 80);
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

    private void DisposeProgressTextHook()
    {
        Interlocked.Exchange(ref _progressTextHook, null)?.Dispose();
    }

}
