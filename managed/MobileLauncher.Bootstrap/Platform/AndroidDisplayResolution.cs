namespace MobileLauncher.Bootstrap.Platform;

public static class AndroidDisplayResolution
{
    public const int DefaultMinWidth = 800;
    public const int DefaultMinHeight = 720;
    public const int MinRenderResolutionPercent = 30;
    public const int MinScaledWidth = 480;
    public const int MinScaledHeight = 270;
    public const int MinCustomWidth = 640;
    public const int MinCustomHeight = 480;
    public const int MaxCustomWidth = 3840;
    public const int MaxCustomHeight = 2160;
    public const int Fixed1080pWidth = 2400;
    public const int Fixed1080pHeight = 1080;

    public static (int Width, int Height) NormalizeLandscape(int width, int height)
    {
        if (width <= 0 || height <= 0)
        {
            throw new ArgumentOutOfRangeException(nameof(width), "Android display dimensions must be positive.");
        }

        return width >= height ? (width, height) : (height, width);
    }

    public static (int Width, int Height) Scale(int width, int height, int percent, int minWidth, int minHeight)
    {
        if (percent is <= 0 or >= 100) return (width, height);

        double minimumScale = Math.Max((double)minWidth / width, (double)minHeight / height);
        double scale = Math.Min(1, Math.Max(percent / 100.0, minimumScale));
        return ((int)Math.Ceiling(width * scale), (int)Math.Ceiling(height * scale));
    }

    public static (int Width, int Height) ClampCustom(int width, int height, int minWidth, int minHeight)
    {
        if (width <= 0 || height <= 0)
        {
            throw new ArgumentOutOfRangeException(nameof(width), "Custom resolution dimensions must be positive.");
        }

        (int landscapeW, int landscapeH) = NormalizeLandscape(width, height);
        int floorW = Math.Max(1, minWidth);
        int floorH = Math.Max(1, minHeight);
        int clampedW = Math.Clamp(landscapeW, floorW, Math.Max(floorW, MaxCustomWidth));
        int clampedH = Math.Clamp(landscapeH, floorH, Math.Max(floorH, MaxCustomHeight));
        return clampedW >= clampedH ? (clampedW, clampedH) : (clampedH, clampedW);
    }

    public static bool TryResolveTarget(
        int displayWidth,
        int displayHeight,
        int renderPercent,
        bool fixed1080p,
        int customWidth,
        int customHeight,
        int minWidth,
        int minHeight,
        out int targetWidth,
        out int targetHeight)
    {
        if (customWidth > 0 && customHeight > 0)
        {
            (targetWidth, targetHeight) = ClampCustom(customWidth, customHeight, MinCustomWidth, MinCustomHeight);
            return true;
        }

        if (fixed1080p)
        {
            (targetWidth, targetHeight) = ClampCustom(Fixed1080pWidth, Fixed1080pHeight, minWidth, minHeight);
            return true;
        }

        if (displayWidth <= 0 || displayHeight <= 0)
        {
            targetWidth = 0;
            targetHeight = 0;
            return false;
        }

        (int normW, int normH) = NormalizeLandscape(displayWidth, displayHeight);
        if (renderPercent is >= MinRenderResolutionPercent and < 100)
        {
            int scaledFloorW = Math.Min(minWidth, MinScaledWidth);
            int scaledFloorH = Math.Min(minHeight, MinScaledHeight);
            (normW, normH) = Scale(normW, normH, renderPercent, scaledFloorW, scaledFloorH);
            targetWidth = Math.Max(normW, scaledFloorW);
            targetHeight = Math.Max(normH, scaledFloorH);
            return true;
        }

        targetWidth = Math.Max(normW, minWidth);
        targetHeight = Math.Max(normH, minHeight);
        return true;
    }

    public static int ComputeRenderTargetMaxSize(int maxScreenWidth) =>
        maxScreenWidth + Math.Max(384, 400 * maxScreenWidth / 1920);
}
