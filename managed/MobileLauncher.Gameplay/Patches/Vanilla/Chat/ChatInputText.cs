using System.Globalization;
using ReLogic.Graphics;

namespace MobileJoystick;

internal sealed class ChatInputText
{
    private DynamicSpriteFont font;
    private string text, plain, withCaret;
    private float scale;
    private int width;

    internal void Clear()
    {
        font = null;
        text = plain = withCaret = null;
    }

    internal string Fit(DynamicSpriteFont currentFont, string value, bool caret, float currentScale, int currentWidth)
    {
        if (!ReferenceEquals(font, currentFont) || text != value || scale != currentScale || width != currentWidth) {
            font = currentFont;
            text = value;
            scale = currentScale;
            width = currentWidth;
            plain = withCaret = null;
        }

        // The cursor blinks independently of edits. Keep both measurements for the current draft.
        if (caret) return withCaret ??= Clip(value + "|");
        return plain ??= Clip(value);
    }

    private string Clip(string value)
    {
        if (value.Length <= 1 || font.MeasureString(value).X * scale <= width) return value;

        // Search whole text elements, leaving at least the final one visible in a narrow field.
        int[] starts = StringInfo.ParseCombiningCharacters(value);
        int low = 0, high = starts.Length - 1;
        while (low < high) {
            int middle = low + (high - low) / 2;
            if (font.MeasureString(value[starts[middle]..]).X * scale > width) low = middle + 1;
            else high = middle;
        }
        return value[starts[low]..];
    }
}
