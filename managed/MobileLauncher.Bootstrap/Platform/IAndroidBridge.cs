namespace MobileLauncher.Bootstrap.Platform;

public enum AndroidThermalPressure
{
    Normal = 0,
    Warm = 1,
    Throttling = 2,
}

public enum AndroidGameStateMode
{
    None = 0,
    GameplayInterruptible = 1,
    GameplayUninterruptible = 2,
    Content = 3,
}

public interface IAndroidBridge
{
    string FilesDirectory { get; }

    string CacheDirectory { get; }

    void RunOnUiThread(Action action);

    bool OpenUrl(string url);

    string? GetClipboardText();

    void SetClipboardText(string text);

    void SetOrientation(bool landscape);

    bool TryGetDisplaySize(out int width, out int height);

    void SetRenderAspect(int width, int height) { }

    void SetFullscreen(bool fullscreen);

    void SetImeVisible(bool visible);

    void ShowToast(string message, bool longDuration = false);

    void ReportFrameRate(int fps) { }

    void SetGameState(bool isLoading, AndroidGameStateMode mode = AndroidGameStateMode.GameplayInterruptible) { }

    void ReportFrameWorkDuration(long targetDurationNanos, long actualDurationNanos) { }

    AndroidThermalPressure GetThermalPressure() => AndroidThermalPressure.Normal;

    float GetThermalHeadroom() => float.NaN;

    int ConsumeMemoryTrimLevel() => 0;

    bool IsFramePacingActive => false;

    void SetTargetFrameRate(int fps) { }

    void RequestFramePacingReset() { }

    void SetStartupStatus(string title, string detail, int progressPercent = -1)
    {
    }

    void HideStartupStatus()
    {
    }

    void NotifyUserExit()
    {
    }

    bool HasPermission(string permission);

    void RequestPermission(string permission, int requestCode);

    ValueTask<string?> PromptTextAsync(
        string title,
        bool password,
        CancellationToken cancellationToken = default);

    ValueTask<AndroidLauncherAction> WaitForLauncherActionAsync(
        CancellationToken cancellationToken = default) =>
        ValueTask.FromResult(AndroidLauncherAction.Cancel);

    void DrainLauncherActions()
    {
    }

    void PumpEvents();

    AndroidEventQueue Events { get; }
}
