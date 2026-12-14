using System.Reflection;
using System.Reflection.Emit;
using System.Runtime.InteropServices;
using MobileLauncher.Bootstrap.Platform;
using MonoMod.Cil;
using MonoMod.RuntimeDetour;

namespace MobileLauncher.Bootstrap.Compatibility;

/// <summary>Android adapters for unmodified tML/FNA release assemblies.</summary>
public sealed class ImportedGameCompatibility : IDisposable
{
    private const BindingFlags Flags = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static | BindingFlags.Instance;
    private readonly List<IDisposable> _hooks = new();
    private readonly Assembly _game;
    private readonly IAndroidBridge _bridge;
    private object? _ime;
    private string _composition = string.Empty;
    private int _userExitNotified;

    public ImportedGameCompatibility(Assembly game, IAndroidBridge bridge, bool needsPlatformAdapters)
    {
        _game = game;
        _bridge = bridge;
        try
        {
            InstallModDevelopment();
            InstallSupportLinkPatch();
            InstallUserExitHook();
            if (!needsPlatformAdapters) return;

            var content = Environment.GetEnvironmentVariable("TML_ANDROID_CONTENT");
            if (string.IsNullOrWhiteSpace(content) || !Directory.Exists(Path.Combine(content, "Images")))
            {
                throw new InvalidOperationException("The imported Terraria Content directory is incomplete.");
            }

            // Resource-only installs have no desktop Steam client. tML's normal Content
            // manager still loads its own overrides and the imported vanilla resources.
            if (OperatingSystem.IsAndroid() && Environment.Version.Major == 11 &&
                game.GetType("Terraria.ModLoader.Engine.InstallVerifier")?.TypeInitializer is { } initializeVerifier)
            {
                _hooks.Add(new ILHook(initializeVerifier, il =>
                {
                    var cursor = new ILCursor(il);
                    while (cursor.TryGotoNext(MoveType.After,
                        instruction => instruction.MatchCall(typeof(RuntimeInformation), nameof(RuntimeInformation.IsOSPlatform))))
                    {
                        // Keep the verifier's Linux GOG hashes and executable selection for imported Linux packages.
                        cursor.Index--;
                        cursor.Remove();
                        cursor.EmitDelegate<Func<OSPlatform, bool>>(os => os == OSPlatform.Linux || RuntimeInformation.IsOSPlatform(os));
                    }
                }));
            }
            Patch("Terraria.ModLoader.Engine.InstallVerifier", "Startup", (_, _) =>
            {
                var verifier = game.GetType("Terraria.ModLoader.Engine.InstallVerifier", true)!;
                var distribution = verifier.GetField("DistributionPlatform", Flags)!;
                distribution.SetValue(null, Enum.Parse(distribution.FieldType, "GoG"));
                verifier.GetField("vanillaExePath", Flags)!.SetValue(null,
                    Path.Combine(Directory.GetParent(content)!.FullName, "Terraria.exe"));
                Console.WriteLine($"[ImportedGame] Using validated Terraria resources: {content}");
                return null;
            }, required: true);

            Patch("Terraria.Main", "InitTMLContentManager", (args, _) =>
            {
                ImportedContentManager.Configure(game, args[0]!, content);
                return null;
            }, required: true);

            ImportedMobileUi.Apply(game, content, _hooks);

            if (File.Exists(Path.Combine(content, "..", "conversion-report.json")) &&
                !File.Exists(Path.Combine(content, "Images", "logo_1.xnb")) &&
                !File.Exists(Path.Combine("Content", "Images", "logo_1.xnb")))
            {
                var splashLoader = Find(game, "Terraria.Initializers.AssetInitializer", "LoadSplashAssets")
                    ?? throw new MissingMethodException("Terraria.Initializers.AssetInitializer", "LoadSplashAssets");
                _hooks.Add(new ILHook(splashLoader, il =>
                {
                    var cursor = new ILCursor(il);
                    if (!cursor.TryGotoNext(MoveType.After, op => op.MatchLdstr(@"Images\logo_")) ||
                        !cursor.TryGotoNext(MoveType.After, op => op.MatchCall<string>(nameof(string.Concat))))
                    {
                        throw new InvalidOperationException("The tModLoader splash asset request has changed.");
                    }

                    // The legacy splash field is initialized but the game never reads it.
                    cursor.EmitDelegate<Func<string, string>>(_ => @"Images\SplashScreens\Splash_1");
                }));
            }

            // SocialMode.None still calls SteamedWraps.Initialize in desktop tML.
            // Preserve tag initialization while preventing its native SteamGameServer fallback.
            Patch("Terraria.Social.Steam.SteamedWraps", "Initialize", (_, _) =>
            {
                ImportedWorkshopCompatibility.Initialize(game.GetType("Terraria.Social.Steam.SteamedWraps", true)!);
                return null;
            });
            Patch("Terraria.Social.Steam.SteamedWraps", "TryInitViaGameServer", (_, _) => false);
            Patch("Terraria.Social.SocialAPI", "Initialize", (args, next) =>
            {
                var method = Find(game, "Terraria.Social.SocialAPI", "Initialize")!;
                var enumType = Nullable.GetUnderlyingType(method.GetParameters()[0].ParameterType)!;
                args[0] = Enum.Parse(enumType, "None");
                return next();
            }, required: true);
            Patch("Terraria.ModLoader.Core.ModOrganizer", "DetectAbnormalSteamWorkshopDownloads", (args, _) =>
            {
                args[0] = null;
                args[1] = string.Empty;
                args[2] = string.Empty;
                return string.Empty;
            });
            Patch("Terraria.Utils", "OpenToURL", (args, _) => { bridge.OpenUrl((string)args[0]!); return null; });
            Patch("Terraria.Utils", "OpenFolder", (args, _) =>
            {
                var path = args[0] as string;
                if (path?.Split(Path.DirectorySeparatorChar).Contains("ModSources") == true)
                    bridge.ShowToast($"请用手机编辑器打开实例中的 {path[path.IndexOf("ModSources", StringComparison.Ordinal)..]}", true);
                else
                    bridge.ShowToast("请使用启动器管理游戏文件");
                return null;
            });

            // The bundled touch patch is the single pointer adapter. This hook
            // only drains lifecycle/IME messages and must call the patched method.
            var mouseInput = Find(game, "Terraria.GameInput.PlayerInput", "MouseInput")
                ?? throw new NotSupportedException("This tML version is missing Android adapter target Terraria.GameInput.PlayerInput.MouseInput.");
            if (mouseInput.IsStatic && mouseInput.ReturnType == typeof(void) && mouseInput.GetParameters().Length == 0)
            {
                _hooks.Add(new Hook(mouseInput, (Action<Action>)OnMouseInput));
            }
            else
            {
                _hooks.Add(new RuntimeMethodHook(mouseInput, (_, next) =>
                {
                    PumpEvents();
                    return next();
                }));
            }

            _ = int.TryParse(Environment.GetEnvironmentVariable("TML_RENDER_RESOLUTION_PERCENT"), out int renderPercent);
            bool decoupledWorldScale = Environment.GetEnvironmentVariable("TML_DECOUPLED_WORLD_SCALE") == "1";
            bool fixed1080p = Environment.GetEnvironmentVariable("TML_FIXED_2400_1080") == "1";
            _ = int.TryParse(Environment.GetEnvironmentVariable("TML_CUSTOM_RESOLUTION_WIDTH"), out int customWidth);
            _ = int.TryParse(Environment.GetEnvironmentVariable("TML_CUSTOM_RESOLUTION_HEIGHT"), out int customHeight);
            _ = int.TryParse(Environment.GetEnvironmentVariable("TML_UI_RESOLUTION_PERCENT"), out int uiPercent);
            if (uiPercent is < 50 or > 100)
            {
                uiPercent = 100;
            }
            bool hasCustomResolution = customWidth > 0 && customHeight > 0;
            bool hasExplicitResolution = hasCustomResolution || fixed1080p;
            // Decoupled World Scale promises an independent UI: the render-percent slider and custom
            // resolution only reach DecoupledWorldScalePatch (the world target), while the UI slider
            // sets the BackBuffer percentage. At 100% the UI stays 1:1 crisp; below that menus and
            // HUD render smaller and are stretched to the panel, which is the cheap trade.
            // Applying no UI percentage at all at 25% (800x534 stretched 4x) made menus and chat
            // unreadable, so the floor is 50%.
            int backBufferPercent = decoupledWorldScale ? uiPercent : renderPercent;
            // True decoupling: a custom/fixed resolution describes the *world* target, so it must not
            // shrink the BackBuffer; the world target is rendered off-screen by
            // DecoupledWorldScalePatch and composited over the UI-resolution BackBuffer.
            bool explicitForBackBuffer = hasExplicitResolution && !decoupledWorldScale;
            string resolutionModeLabel;
            if (decoupledWorldScale)
            {
                string worldLabel = hasCustomResolution
                    ? $"{customWidth}x{customHeight}"
                    : fixed1080p
                        ? "2400x1080"
                        : renderPercent is >= 25 and < 100 ? $"{renderPercent}%" : "native";
                resolutionModeLabel = $"decoupled-ui({uiPercent}%)/world({worldLabel})";
            }
            else if (hasCustomResolution)
            {
                resolutionModeLabel = $"custom({customWidth}x{customHeight})";
            }
            else if (fixed1080p)
            {
                resolutionModeLabel = "fixed(2400x1080)";
            }
            else if (renderPercent is >= 25 and < 100)
            {
                resolutionModeLabel = $"scale({renderPercent}%)";
            }
            else
            {
                resolutionModeLabel = "native(100%)";
            }

            var mainType = game.GetType("Terraria.Main", throwOnError: true)!;
            var fnaAssembly = mainType.BaseType?.Assembly;
            var gdmType = fnaAssembly?.GetType("Microsoft.Xna.Framework.GraphicsDeviceManager", throwOnError: false);
            var onClientSizeChanged = gdmType?.GetMethod("INTERNAL_OnClientSizeChanged", Flags);
            if (onClientSizeChanged is not null)
            {
                // On Android, SDL_WINDOWEVENT_RESIZED reports the physical Surface size
                // (e.g. after immersive-bar transitions, 180-degree flips, or FullscreenPresentPatch
                // drawable sync). Letting FNA apply ClientBounds directly overwrites the launcher's
                // scaled/custom backbuffer; Main's UpdateDisplaySettings -> SetDisplayMode path
                // applies real display size changes through the configured resolution policy.
                _hooks.Add(new Hook(onClientSizeChanged,
                    (Action<Action<object, object, EventArgs>, object, object, EventArgs>)((_, _, _, _) => { })));
            }

            var minWidthField = mainType.GetField("minScreenW", Flags);
            var minHeightField = mainType.GetField("minScreenH", Flags);
            var maxWidthField = mainType.GetField("maxScreenW", Flags);
            var maxHeightField = mainType.GetField("maxScreenH", Flags);
            var renderTargetMaxField = mainType.GetField("_renderTargetMaxSize", Flags);
            var screenWidthField = mainType.GetField("screenWidth", Flags);
            var screenHeightField = mainType.GetField("screenHeight", Flags);
            var graphicsField = mainType.GetField("graphics", Flags);

            var getScreenW = CreateStaticIntGetter(screenWidthField);
            var getScreenH = CreateStaticIntGetter(screenHeightField);
            var getMinW = CreateStaticIntGetter(minWidthField);
            var setMinW = CreateStaticIntSetter(minWidthField);
            var getMinH = CreateStaticIntGetter(minHeightField);
            var setMinH = CreateStaticIntSetter(minHeightField);
            var getMaxW = CreateStaticIntGetter(maxWidthField);
            var setMaxW = CreateStaticIntSetter(maxWidthField);
            var getMaxH = CreateStaticIntGetter(maxHeightField);
            var setMaxH = CreateStaticIntSetter(maxHeightField);
            var getRtMax = CreateStaticIntGetter(renderTargetMaxField);
            var setRtMax = CreateStaticIntSetter(renderTargetMaxField);

            var prefWProp = gdmType?.GetProperty("PreferredBackBufferWidth", Flags);
            var prefHProp = gdmType?.GetProperty("PreferredBackBufferHeight", Flags);
            var graphicsDeviceProp = gdmType?.GetProperty("GraphicsDevice", Flags);
            var gdType = fnaAssembly?.GetType("Microsoft.Xna.Framework.Graphics.GraphicsDevice", throwOnError: false);
            var presParamsProp = gdType?.GetProperty("PresentationParameters", Flags);
            var ppType = fnaAssembly?.GetType("Microsoft.Xna.Framework.Graphics.PresentationParameters", throwOnError: false);
            var bbWProp = ppType?.GetProperty("BackBufferWidth", Flags);
            var bbHProp = ppType?.GetProperty("BackBufferHeight", Flags);
            var displayOrientationProp = ppType?.GetProperty("DisplayOrientation", Flags);
            object? portraitOrientation = null;
            if (displayOrientationProp?.PropertyType is { IsEnum: true } orientType)
            {
                try { portraitOrientation = Enum.Parse(orientType, "Portrait"); }
                catch { /* ignore if enum shape differs */ }
            }

            Func<object, int>? getPrefW = CreateInstanceIntGetter(prefWProp);
            Action<object, int>? setPrefW = CreateInstanceIntSetter(prefWProp);
            Func<object, int>? getPrefH = CreateInstanceIntGetter(prefHProp);
            Func<object, object?>? getGraphicsDevice = CreateInstanceObjectGetter(graphicsDeviceProp);
            Func<object, object?>? getPresParams = CreateInstanceObjectGetter(presParamsProp);
            Func<object, int>? getBbW = CreateInstanceIntGetter(bbWProp);
            Func<object, int>? getBbH = CreateInstanceIntGetter(bbHProp);

            int cachedMinW = -1;
            int cachedMinH = -1;
            int lastDisplayW = -1;
            int lastDisplayH = -1;
            int cachedTargetW = 0;
            int cachedTargetH = 0;
            int loggedTargetW = -1;
            int loggedTargetH = -1;
            int announcedW = -1;
            int announcedH = -1;
            bool fullscreenApplied = false;
            bool inSetDisplayMode = false;
            int mismatchRetries = 0;
            object? cachedGraphics = null;

            void EnsureMainLimits(int targetW, int targetH)
            {
                int currentMinW = getMinW?.Invoke() ?? 0;
                if (setMinW is not null && currentMinW > 0 && targetW < currentMinW)
                {
                    setMinW(targetW);
                }

                int currentMinH = getMinH?.Invoke() ?? 0;
                if (setMinH is not null && currentMinH > 0 && targetH < currentMinH)
                {
                    setMinH(targetH);
                }

                int currentMaxW = getMaxW?.Invoke() ?? 0;
                int effectiveMaxW = currentMaxW;
                if (setMaxW is not null && targetW > currentMaxW)
                {
                    effectiveMaxW = targetW;
                    setMaxW(targetW);
                }

                int currentMaxH = getMaxH?.Invoke() ?? 0;
                if (setMaxH is not null && targetH > currentMaxH)
                {
                    setMaxH(targetH);
                }

                if (getRtMax is not null && setRtMax is not null && effectiveMaxW > 0)
                {
                    int neededRtMax = AndroidDisplayResolution.ComputeRenderTargetMaxSize(effectiveMaxW);
                    if (getRtMax() < neededRtMax)
                    {
                        setRtMax(neededRtMax);
                    }
                }
            }

            void ForceApplyIfDesynced(int targetW, int targetH)
            {
                if (inSetDisplayMode || graphicsField is null || getPrefW is null || setPrefW is null || getPrefH is null)
                {
                    return;
                }

                cachedGraphics ??= graphicsField.GetValue(null);
                if (cachedGraphics is null) return;

                bool screenMismatch = (getScreenW is not null && getScreenW() != targetW)
                    || (getScreenH is not null && getScreenH() != targetH);

                bool backBufferMismatch = false;
                var device = getGraphicsDevice?.Invoke(cachedGraphics);
                var pp = device is not null ? getPresParams?.Invoke(device) : null;
                if (pp is not null && getBbW is not null && getBbH is not null)
                {
                    int bbW = getBbW(pp);
                    int bbH = getBbH(pp);
                    if (bbW > 0 && bbH > 0 && (bbW != targetW || bbH != targetH))
                    {
                        bool transientPortraitSwap = bbW == targetH && bbH == targetW
                            && portraitOrientation is not null
                            && Equals(displayOrientationProp?.GetValue(pp), portraitOrientation);
                        backBufferMismatch = !transientPortraitSwap;
                    }
                }

                if (!screenMismatch && !backBufferMismatch)
                {
                    mismatchRetries = 0;
                    return;
                }

                // Main.SetDisplayMode short-circuits when graphics.IsFullScreen is true and
                // PreferredBackBufferWidth/Height already match (width, height), even if
                // Main.screenWidth was clamped by ClientInitialize or the backbuffer drifted.
                if (getPrefW(cachedGraphics) == targetW && getPrefH(cachedGraphics) == targetH && mismatchRetries < 3)
                {
                    mismatchRetries++;
                    setPrefW(cachedGraphics, 0);
                }
            }

            // Temporary on-screen readout so the applied UI/world resolution is visible without
            // digging through logcat. Remove once the decoupled path is verified on device.
            void AnnounceResolution(int width, int height)
            {
                if (width == announcedW && height == announcedH)
                {
                    return;
                }

                announcedW = width;
                announcedH = height;
                string panel = bridge.TryGetDisplaySize(out int panelW, out int panelH)
                    ? $"{panelW}x{panelH}"
                    : "unknown";
                try
                {
                    bridge.ShowToast($"[render] UI {width}x{height} | {resolutionModeLabel} | panel {panel}", true);
                }
                catch
                {
                    // Toasts are diagnostic only; never let them break the launch.
                }
            }

            // Reads the composite-path counters exposed by DecoupledWorldScalePatch so the toast can
            // tell whether mod EndCapture hooks force the extra native-resolution pass every frame.
            string DescribeWorldCompositePath()
            {
                string path = ReadWorldCompositePath(out int fast, out int native, out string reason);
                return $"path={path} fast={fast} native={native} reason={reason}";
            }

            string ReadWorldCompositePath(out int fast, out int native, out string reason)
            {
                fast = 0;
                native = 0;
                reason = "?";
                try
                {
                    Assembly? patches = null;
                    foreach (Assembly candidate in AppDomain.CurrentDomain.GetAssemblies())
                    {
                        if (candidate.GetName().Name == "MobileLauncher.Patches")
                        {
                            patches = candidate;
                            break;
                        }
                    }

                    var patchType = patches?.GetType("MobileLauncher.Patches.Performance.DecoupledWorldScalePatch");
                    if (patchType is null)
                    {
                        return "unavailable";
                    }

                    const BindingFlags StaticAny = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static;
                    string path = patchType.GetProperty("LastEndCapturePath", StaticAny)?.GetValue(null) as string ?? "?";
                    fast = patchType.GetProperty("FastPathFrames", StaticAny)?.GetValue(null) is int fastFrames ? fastFrames : 0;
                    native = patchType.GetProperty("NativePathFrames", StaticAny)?.GetValue(null) is int nativeFrames ? nativeFrames : 0;
                    string fullReason = patchType.GetProperty("LastNativeReason", StaticAny)?.GetValue(null) as string ?? "?";
                    reason = fullReason.Length > 90 ? fullReason[..90] + "..." : fullReason;
                    return path;
                }
                catch
                {
                    return "?";
                }
            }

            void ResolveAndroidDisplaySize(ref int width, ref int height, ref bool fullscreen)
            {
                if (cachedMinW < 0)
                {
                    // Read lazily after Terraria.Main..cctor() runs during tML startup.
                    cachedMinW = (int?)minWidthField?.GetValue(null) ?? AndroidDisplayResolution.DefaultMinWidth;
                    cachedMinH = (int?)minHeightField?.GetValue(null) ?? AndroidDisplayResolution.DefaultMinHeight;
                }

                bool hasTarget = false;
                if (explicitForBackBuffer)
                {
                    if (cachedTargetW <= 0 || cachedTargetH <= 0)
                    {
                        hasTarget = AndroidDisplayResolution.TryResolveTarget(
                            0, 0, renderPercent, fixed1080p, customWidth, customHeight,
                            cachedMinW, cachedMinH, out cachedTargetW, out cachedTargetH);
                        fullscreenApplied = false;
                        mismatchRetries = 0;
                    }
                    else
                    {
                        hasTarget = true;
                    }
                }
                else if (bridge.TryGetDisplaySize(out var rawW, out var rawH))
                {
                    if (rawW != lastDisplayW || rawH != lastDisplayH || cachedTargetW <= 0 || cachedTargetH <= 0)
                    {
                        if (AndroidDisplayResolution.TryResolveTarget(
                            rawW, rawH, backBufferPercent, fixed1080p: false, customWidth: 0, customHeight: 0,
                            cachedMinW, cachedMinH, out int resolvedW, out int resolvedH))
                        {
                            // Decoupled mode keeps the UI BackBuffer at the true display size. Capping it to
                            // 1080p (the old "razor-sharp" trick) upscaled the whole UI by 1.6x on 1440p+
                            // panels, which made menus and chat text oversized and soft.
                            if (lastDisplayW > 0 && (lastDisplayW != rawW || lastDisplayH != rawH))
                                AppContext.SetData("MobileLauncher.RenderResolution", null);
                            lastDisplayW = rawW;
                            lastDisplayH = rawH;
                            cachedTargetW = resolvedW;
                            cachedTargetH = resolvedH;
                            fullscreenApplied = false;
                            mismatchRetries = 0;
                        }
                    }

                    hasTarget = cachedTargetW > 0 && cachedTargetH > 0;
                }

                var selected = AppContext.GetData("MobileLauncher.RenderResolution") as (int Width, int Height)?;
                if (hasTarget || selected.HasValue)
                {
                    (width, height) = selected ?? (cachedTargetW, cachedTargetH);
                    fullscreen = true;
                    AnnounceResolution(width, height);
                    EnsureMainLimits(width, height);
                    ForceApplyIfDesynced(width, height);
                    if (width != loggedTargetW || height != loggedTargetH)
                    {
                        loggedTargetW = width;
                        loggedTargetH = height;
                        Console.WriteLine(
                            $"[ImportedGame] Resolved display resolution: {width}x{height} " +
                            $"(mode={resolutionModeLabel}, display={lastDisplayW}x{lastDisplayH}).");
                    }
                }

                if (!fullscreenApplied)
                {
                    bridge.SetFullscreen(true);
                    fullscreenApplied = true;
                }
            }

            var setDisplayMode = Find(game, "Terraria.Main", "SetDisplayMode")
                ?? throw new NotSupportedException("This tML version is missing Android adapter target Terraria.Main.SetDisplayMode.");
            var setDisplayParams = setDisplayMode.GetParameters();
            if (setDisplayMode.IsStatic && setDisplayMode.ReturnType == typeof(void) &&
                setDisplayParams.Length == 3 &&
                setDisplayParams[0].ParameterType == typeof(int) &&
                setDisplayParams[1].ParameterType == typeof(int) &&
                setDisplayParams[2].ParameterType == typeof(bool))
            {
                _hooks.Add(new Hook(setDisplayMode, (Action<Action<int, int, bool>, int, int, bool>)((orig, width, height, fullscreen) =>
                {
                    ResolveAndroidDisplaySize(ref width, ref height, ref fullscreen);
                    bool outer = !inSetDisplayMode;
                    inSetDisplayMode = true;
                    try
                    {
                        orig(width, height, fullscreen);
                    }
                    finally
                    {
                        if (outer) inSetDisplayMode = false;
                    }
                })));
            }
            else
            {
                Patch("Terraria.Main", "SetDisplayMode", (args, next) =>
                {
                    int w = (int)args[0]!;
                    int h = (int)args[1]!;
                    bool fs = (bool)args[2]!;
                    ResolveAndroidDisplaySize(ref w, ref h, ref fs);
                    args[0] = w;
                    args[1] = h;
                    args[2] = fs;
                    bool outer = !inSetDisplayMode;
                    inSetDisplayMode = true;
                    try
                    {
                        return next();
                    }
                    finally
                    {
                        if (outer) inSetDisplayMode = false;
                    }
                }, required: true);
            }

            // Safety net: with Decoupled World Scale + an explicit resolution the BackBuffer must
            // stay at the panel size (the custom size is only the world render target). If a device
            // applies its initial display mode before the surface reports its real size, the
            // BackBuffer can stay at the small world size and the whole UI gets upscaled ~10x.
            // Re-apply the native size a few times when that drift is detected.
            if (decoupledWorldScale && hasExplicitResolution)
            {
                var updateMethod = Find(game, "Terraria.Main", "Update");
                var updateParameters = updateMethod?.GetParameters();
                if (updateMethod is not null &&
                    updateParameters is { Length: 1 } &&
                    updateParameters[0].ParameterType.FullName == "Microsoft.Xna.Framework.GameTime")
                {
                    int ticks = 0;
                    int repairs = 0;
                    bool announcedRuntime = false;
                    string? lastCompositePath = null;
                    int pathToasts = 0;
                    _hooks.Add(new Hook(updateMethod, (Action<Action<object, object>, object, object>)((orig, self, time) =>
                    {
                        orig(self, time);
                        ticks++;
                        if (!announcedRuntime && ticks >= 120)
                        {
                            announcedRuntime = true;
                            try
                            {
                                var rtGraphics = cachedGraphics ?? graphicsField?.GetValue(null);
                                cachedGraphics ??= rtGraphics;
                                var rtDevice = rtGraphics is null ? null : getGraphicsDevice?.Invoke(rtGraphics);
                                var rtParams = rtDevice is null ? null : getPresParams?.Invoke(rtDevice);
                                int rtW = rtParams is not null && getBbW is not null ? getBbW(rtParams!) : 0;
                                int rtH = rtParams is not null && getBbH is not null ? getBbH(rtParams!) : 0;
                                int screenW = getScreenW?.Invoke() ?? 0;
                                int screenH = getScreenH?.Invoke() ?? 0;
                                object? uiScaleValue = mainType.GetProperty("UIScale", Flags)?.GetValue(null)
                                    ?? mainType.GetField("UIScale", Flags)?.GetValue(null);
                                string uiScale = uiScaleValue is float scale ? scale.ToString("0.00") : "?";
                                lastCompositePath = ReadWorldCompositePath(out _, out _, out _);
                                bridge.ShowToast(
                                    $"[render] bb={rtW}x{rtH} scr={screenW}x{screenH} ui={uiScale} {resolutionModeLabel} {DescribeWorldCompositePath()}", true);
                            }
                            catch
                            {
                                // Diagnostics only.
                            }
                        }

                        // Also report when the composite path switches (menu fast-blit -> in-world
                        // native-filter, or a filter starting/stopping), capped so it cannot spam.
                        if (ticks >= 150 && pathToasts < 6 && ticks % 90 == 0)
                        {
                            string currentPath = ReadWorldCompositePath(out _, out _, out _);
                            if (lastCompositePath is null)
                            {
                                lastCompositePath = currentPath;
                            }
                            else if (currentPath != lastCompositePath)
                            {
                                lastCompositePath = currentPath;
                                pathToasts++;
                                try
                                {
                                    bridge.ShowToast($"[render] {DescribeWorldCompositePath()}", true);
                                }
                                catch
                                {
                                    // Diagnostics only.
                                }
                            }
                        }

                        if (inSetDisplayMode || repairs >= 4 || ticks % 90 != 0)
                        {
                            return;
                        }

                        if (!bridge.TryGetDisplaySize(out int displayW, out int displayH))
                        {
                            return;
                        }

                        var graphics = cachedGraphics ?? graphicsField?.GetValue(null);
                        cachedGraphics ??= graphics;
                        var device = graphics is null ? null : getGraphicsDevice?.Invoke(graphics);
                        var pp = device is null ? null : getPresParams?.Invoke(device);
                        if (pp is null || getBbW is null || getBbH is null)
                        {
                            return;
                        }

                        int bbW = getBbW(pp);
                        int bbH = getBbH(pp);
                        // Compare against the resolved target, not the panel: with the decoupled UI
                        // slider the BackBuffer is intentionally a percentage of the panel, and the
                        // old panel comparison "repaired" it back to native every 1.5 s.
                        int expectedW = cachedTargetW > 0 ? cachedTargetW : displayW;
                        int expectedH = cachedTargetH > 0 ? cachedTargetH : displayH;
                        if (bbW <= 0 || bbH <= 0 || (bbW == expectedW && bbH == expectedH))
                        {
                            return;
                        }

                        repairs++;
                        Console.WriteLine(
                            $"[ImportedGame] BackBuffer {bbW}x{bbH} does not match requested {expectedW}x{expectedH}; re-applying UI resolution.");
                        try
                        {
                            bridge.ShowToast($"[render] repair {bbW}x{bbH} -> {expectedW}x{expectedH}", true);
                        }
                        catch
                        {
                            // Diagnostics only.
                        }

                        try
                        {
                            setDisplayMode.Invoke(null, new object[] { expectedW, expectedH, true });
                        }
                        catch (Exception failure)
                        {
                            Console.WriteLine($"[ImportedGame] Native UI re-apply failed: {failure.Message}");
                        }
                    })));
                }
            }

            var relogic = Assembly.Load(new AssemblyName("ReLogic"));
            PatchAssembly(relogic, "ReLogic.Localization.IME.PlatformIme", "Enable", (args, next) =>
            {
                _ime = args[0];
                bridge.SetImeVisible(true);
                return next();
            });
            PatchAssembly(relogic, "ReLogic.Localization.IME.PlatformIme", "Disable", (_, next) =>
            {
                bridge.SetImeVisible(false);
                _composition = string.Empty;
                return next();
            });
            PatchAssembly(relogic, "ReLogic.Localization.IME.FnaIme", "get_CompositionString", (_, _) => _composition);
            // FnaIme receives committed characters from SDL's existing TextInputEXT event.
            Patch("Terraria.ModLoader.UI.UIFocusInputTextField", "Focus", (_, next) =>
            {
                var result = next();
                RequestIme();
                return result;
            });
            Patch("Terraria.ModLoader.UI.UIFocusInputTextField", "LeftClick", (_, next) =>
            {
                var result = next();
                RequestIme();
                return result;
            });
            PatchAssembly(relogic, "ReLogic.OS.Linux.Clipboard", "GetClipboard", (_, _) => bridge.GetClipboardText() ?? string.Empty);
            PatchAssembly(relogic, "ReLogic.OS.Linux.Clipboard", "SetClipboard", (args, _) =>
            {
                bridge.SetClipboardText((string)args[1]!); return null;
            });
            Console.WriteLine($"[ImportedGame] Installed {_hooks.Count} Android runtime adapters for {game.GetName().Version}.");
        }
        catch
        {
            Dispose();
            throw;
        }
    }

    private void RequestIme()
    {
        if (_ime is not null)
            _ime.GetType().GetMethod("Enable", Flags)!.Invoke(_ime, null);
        else
            _bridge.SetImeVisible(true);
    }

    private void InstallModDevelopment()
    {
        var directory = Environment.GetEnvironmentVariable("TML_MOD_DEVELOPMENT_REFS");
        if (string.IsNullOrEmpty(directory)) return;
        bool ready = false;
        // Install lazily. ModCompile initializes its paths from the selected save directory,
        // which tML only sets after entering Main.
        Patch("Terraria.GameContent.UI.States.UIWorkshopHub", "Click_OpenModSourcesMenu", (_, next) =>
        {
            if (!Directory.Exists(directory))
            {
                _bridge.ShowToast("请先在启动器「设置 → 游戏与运行」下载 模组开发环境", true);
                return null;
            }
            if (!ready)
            {
                try
                {
                    var sdkCheck = Find(_game, "Terraria.ModLoader.UI.UIModSources", "IsCompatibleDotnetSdkAvailable");
                    var compile = Find(_game, "Terraria.ModLoader.Core.ModCompile", "RoslynCompile");
                    if (sdkCheck is null || compile is null)
                        throw new NotSupportedException("Missing mod compiler or SDK check.");
                    var compilerHook = MobileModCompiler.UseReferencePack(compile, directory);
                    try { _hooks.Add(new RuntimeMethodHook(sdkCheck, (_, _) => true)); }
                    catch { compilerHook.Dispose(); throw; }
                    _hooks.Add(compilerHook);
                    ready = true;
                }
                catch (Exception error)
                {
                    Console.Error.WriteLine($"[ImportedGame] Mod development unavailable: {error}");
                    _bridge.ShowToast("此 tModLoader 版本无法使用手机模组编译器，请查看游戏日志", true);
                    return null;
                }
            }
            return next();
        });
    }

    private void InstallSupportLinkPatch()
    {
        if (Environment.GetEnvironmentVariable("TML_DEDICATED_SERVER") == "1") return;
        const string replacementDisplay = "ifdian.net/a/FireworkSky";
        const string replacementUrl = "https://ifdian.net/a/FireworkSky";

        bool TryPatchMethod(MethodInfo method)
        {
            int replaced = 0;
            ILHook? hook = null;
            try
            {
                hook = new ILHook(method, il =>
                {
                    foreach (var instruction in il.Instrs)
                    {
                        if (instruction.OpCode != Mono.Cecil.Cil.OpCodes.Ldstr || instruction.Operand is not string text)
                        {
                            continue;
                        }

                        if (string.Equals(text, "patreon.com/tModLoader", StringComparison.OrdinalIgnoreCase))
                        {
                            instruction.Operand = replacementDisplay;
                            replaced++;
                        }
                        else if (string.Equals(text, "https://www.patreon.com/tModLoader", StringComparison.OrdinalIgnoreCase)
                            || string.Equals(text, "https://patreon.com/tModLoader", StringComparison.OrdinalIgnoreCase)
                            || string.Equals(text, "http://www.patreon.com/tModLoader", StringComparison.OrdinalIgnoreCase)
                            || string.Equals(text, "http://patreon.com/tModLoader", StringComparison.OrdinalIgnoreCase))
                        {
                            instruction.Operand = replacementUrl;
                            replaced++;
                        }
                    }
                });
                if (replaced > 0)
                {
                    _hooks.Add(hook);
                    Console.WriteLine($"[ImportedGame] Patched support link in {method.DeclaringType?.FullName}.{method.Name} ({replaced} string(s)).");
                    return true;
                }

                hook.Dispose();
                return false;
            }
            catch (Exception error)
            {
                hook?.Dispose();
                Console.WriteLine($"[ImportedGame] Skipping support link patch on {method.DeclaringType?.FullName}.{method.Name}: {error.Message}");
                return false;
            }
        }

        var mainType = _game.GetType("Terraria.Main", throwOnError: false);
        if (mainType is null) return;

        bool patched = false;
        foreach (var method in mainType.GetMethods(Flags))
        {
            if (method.Name == "DrawVersionNumber" && !method.ContainsGenericParameters && !method.IsAbstract)
            {
                patched |= TryPatchMethod(method);
            }
        }

        if (!patched)
        {
            foreach (var typeName in new[] { "Terraria.Main", "Terraria.ModLoader.UI.Interface" })
            {
                var type = _game.GetType(typeName, throwOnError: false);
                if (type is null) continue;
                foreach (var method in type.GetMethods(Flags))
                {
                    if (method.DeclaringType != type || method.ContainsGenericParameters || method.IsAbstract)
                    {
                        continue;
                    }

                    if (method.Name == "DrawVersionNumber") continue;
                    if (method.Name.Contains("Version", StringComparison.OrdinalIgnoreCase)
                        || method.Name.Contains("Patreon", StringComparison.OrdinalIgnoreCase)
                        || method.Name.Contains("Support", StringComparison.OrdinalIgnoreCase))
                    {
                        patched |= TryPatchMethod(method);
                    }
                }
            }
        }
    }

    private void InstallUserExitHook()
    {
        if (Environment.GetEnvironmentVariable("TML_DEDICATED_SERVER") == "1") return;

        void NotifyUserExitOnce(string source)
        {
            if (Interlocked.Exchange(ref _userExitNotified, 1) != 0) return;
            Console.WriteLine($"[ImportedGame] User-requested game exit detected ({source}).");
            try
            {
                _bridge.NotifyUserExit();
            }
            catch (Exception error)
            {
                Console.Error.WriteLine($"[ImportedGame] Failed to notify Android of user exit: {error.Message}");
            }
        }

        var mainType = _game.GetType("Terraria.Main", throwOnError: false);
        if (mainType is null) return;

        // Clicking Exit in the main menu sets Main.GameAskedToQuit = true, which Main.Update handles via Main.QuitGame().
        Patch("Terraria.Main", "QuitGame", (_, next) =>
        {
            NotifyUserExitOnce("Main.QuitGame");
            return next();
        });

        // Future-version fallback: if QuitGame is renamed or inlined, detect Game.Exit() when Main.GameAskedToQuit is true.
        var gameAskedToQuitField = mainType.GetField("GameAskedToQuit", Flags);
        var fnaAssembly = mainType.BaseType?.Assembly;
        if (fnaAssembly is not null && gameAskedToQuitField is not null)
        {
            PatchAssembly(fnaAssembly, "Microsoft.Xna.Framework.Game", "Exit", (_, next) =>
            {
                if (gameAskedToQuitField.GetValue(null) is true)
                {
                    NotifyUserExitOnce("Game.Exit");
                }
                return next();
            });
        }
    }

    private void OnMouseInput(Action next)
    {
        PumpEvents();
        next();
    }

    private void PumpEvents()
    {
        while (_bridge.Events.TryDequeue(out var input))
        {
            if (input.Kind == AndroidInputEventKind.ImeComposition)
            {
                _composition = input.Text ?? string.Empty;
            }

            if (input.Kind == AndroidInputEventKind.ImeCommit)
            {
                _composition = string.Empty;
            }

            if (input.Kind == AndroidInputEventKind.ImeVisibility && input.Action == 1 && !input.Focused && _ime is not null)
            {
                _ime.GetType().GetMethod("Disable", Flags)?.Invoke(_ime, null);
                _game.GetType("Terraria.GameInput.PlayerInput")?.GetField("WritingText", Flags)?.SetValue(null, false);
                var mainType = _game.GetType("Terraria.Main");
                if (mainType?.GetField("drawingPlayerChat", Flags)?.GetValue(null) is true)
                {
                    mainType.GetMethod("ClosePlayerChat", Flags, Type.EmptyTypes)?.Invoke(null, null);
                }
            }
        }
    }

    private void Patch(string type, string method, Func<object?[], Func<object?>, object?> intercept, bool required = false) =>
        PatchAssembly(_game, type, method, intercept, required);

    private void PatchAssembly(Assembly assembly, string type, string method,
        Func<object?[], Func<object?>, object?> intercept, bool required = false)
    {
        var target = Find(assembly, type, method);
        if (target is null)
        {
            if (required)
            {
                throw new NotSupportedException($"This tML version is missing Android adapter target {type}.{method}.");
            }

            Console.WriteLine($"[ImportedGame] Optional adapter unavailable: {type}.{method}");
            return;
        }
        _hooks.Add(new RuntimeMethodHook(target, intercept));
    }

    private static MethodInfo? Find(Assembly assembly, string type, string name) =>
        assembly.GetType(type)?.GetMethods(Flags).FirstOrDefault(method => method.Name == name && !method.ContainsGenericParameters);

    private static Func<int>? CreateStaticIntGetter(FieldInfo? field)
    {
        if (field is null || field.FieldType != typeof(int) || !field.IsStatic) return null;
        try
        {
            var dm = new DynamicMethod($"Get_{field.DeclaringType?.Name}_{field.Name}", typeof(int), Type.EmptyTypes, typeof(ImportedGameCompatibility), skipVisibility: true);
            var il = dm.GetILGenerator();
            il.Emit(OpCodes.Ldsfld, field);
            il.Emit(OpCodes.Ret);
            return dm.CreateDelegate<Func<int>>();
        }
        catch { return () => (int)field.GetValue(null)!; }
    }

    private static Action<int>? CreateStaticIntSetter(FieldInfo? field)
    {
        if (field is null || field.FieldType != typeof(int) || !field.IsStatic || field.IsLiteral) return null;
        try
        {
            var dm = new DynamicMethod($"Set_{field.DeclaringType?.Name}_{field.Name}", typeof(void), new[] { typeof(int) }, typeof(ImportedGameCompatibility), skipVisibility: true);
            var il = dm.GetILGenerator();
            il.Emit(OpCodes.Ldarg_0);
            il.Emit(OpCodes.Stsfld, field);
            il.Emit(OpCodes.Ret);
            return dm.CreateDelegate<Action<int>>();
        }
        catch { return value => field.SetValue(null, value); }
    }

    private static Func<object, int>? CreateInstanceIntGetter(PropertyInfo? property)
    {
        var getter = property?.GetGetMethod(nonPublic: true);
        if (getter is null || property!.PropertyType != typeof(int) || getter.IsStatic || property.DeclaringType is null) return null;
        try
        {
            var dm = new DynamicMethod($"Get_{property.DeclaringType.Name}_{property.Name}", typeof(int), new[] { typeof(object) }, typeof(ImportedGameCompatibility), skipVisibility: true);
            var il = dm.GetILGenerator();
            il.Emit(OpCodes.Ldarg_0);
            il.Emit(OpCodes.Castclass, property.DeclaringType);
            il.Emit(OpCodes.Callvirt, getter);
            il.Emit(OpCodes.Ret);
            return dm.CreateDelegate<Func<object, int>>();
        }
        catch { return target => (int)getter.Invoke(target, null)!; }
    }

    private static Action<object, int>? CreateInstanceIntSetter(PropertyInfo? property)
    {
        var setter = property?.GetSetMethod(nonPublic: true);
        if (setter is null || property!.PropertyType != typeof(int) || setter.IsStatic || property.DeclaringType is null) return null;
        try
        {
            var dm = new DynamicMethod($"Set_{property.DeclaringType.Name}_{property.Name}", typeof(void), new[] { typeof(object), typeof(int) }, typeof(ImportedGameCompatibility), skipVisibility: true);
            var il = dm.GetILGenerator();
            il.Emit(OpCodes.Ldarg_0);
            il.Emit(OpCodes.Castclass, property.DeclaringType);
            il.Emit(OpCodes.Ldarg_1);
            il.Emit(OpCodes.Callvirt, setter);
            il.Emit(OpCodes.Ret);
            return dm.CreateDelegate<Action<object, int>>();
        }
        catch { return (target, value) => setter.Invoke(target, new object[] { value }); }
    }

    private static Func<object, object?>? CreateInstanceObjectGetter(PropertyInfo? property)
    {
        var getter = property?.GetGetMethod(nonPublic: true);
        if (getter is null || getter.IsStatic || property!.DeclaringType is null || property.PropertyType.IsValueType) return null;
        try
        {
            var dm = new DynamicMethod($"GetObj_{property.DeclaringType.Name}_{property.Name}", typeof(object), new[] { typeof(object) }, typeof(ImportedGameCompatibility), skipVisibility: true);
            var il = dm.GetILGenerator();
            il.Emit(OpCodes.Ldarg_0);
            il.Emit(OpCodes.Castclass, property.DeclaringType);
            il.Emit(OpCodes.Callvirt, getter);
            il.Emit(OpCodes.Ret);
            return dm.CreateDelegate<Func<object, object?>>();
        }
        catch { return target => getter.Invoke(target, null); }
    }

    public void Dispose()
    {
        for (var index = _hooks.Count - 1; index >= 0; index--)
        {
            _hooks[index].Dispose();
        }

        _hooks.Clear();
    }
}
