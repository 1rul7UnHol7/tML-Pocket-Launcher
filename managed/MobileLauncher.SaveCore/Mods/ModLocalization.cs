using System.Text;
using System.Text.RegularExpressions;

namespace MobileLauncher.SaveCore;

// A small data-only tokenizer for tML localization. It skips unknown namespaces and
// never evaluates format strings, references, or code supplied by a package.
internal sealed class ModLocalization
{
    private static readonly Regex Culture = new(@"^([a-z]{2})(?:[-_](?:hans|hant|[a-z]{2}))?(?:[_.](.*))?$",
        RegexOptions.CultureInvariant | RegexOptions.IgnoreCase | RegexOptions.NonBacktracking);
    private readonly Dictionary<string, Dictionary<string, (int Rank, string Text)>> fields = new(StringComparer.OrdinalIgnoreCase);
    private int remaining = 1024 * 1024;
    private readonly string language;
    internal ModLocalization(string language, IEnumerable<string> keys)
    {
        this.language = language.Split('-', '_')[0].ToLowerInvariant();
        foreach (var key in keys) fields[key] = new();
    }

    internal string? Get(string key, string field) => fields[key].GetValueOrDefault(field).Text;

    internal void Collect(ModArchive pack, ModArchive.Budget budget, CancellationToken ct)
    {
        foreach (var entry in pack.Texts.OrderByDescending(x => x.Path.Contains("Items", StringComparison.OrdinalIgnoreCase))) {
            ct.ThrowIfCancellationRequested();
            if (budget.TextFiles <= 0 || budget.TextBytes <= 0 || remaining <= 0) break;
            int charge = Math.Max(entry.Packed, entry.Size);
            if (charge > budget.TextBytes) continue;
            var parts = entry.Path[..^6].Split('/'); // strip .hjson
            int i = Array.FindIndex(parts, p => Culture.IsMatch(p));
            if (i == -1) continue;
            var match = Culture.Match(parts[i]);
            string locale = match.Groups[1].Value.ToLowerInvariant();
            if (locale != language && locale != "en") continue;
            parts[i] = match.Groups[2].Value;
            string prefix = string.Join('.', parts.Skip(i).Where(p => p.Length != 0));
            budget.TextFiles--;
            budget.TextBytes -= charge;
            try {
                var source = ModArchive.Utf8.GetString(pack.Read(entry, ct));
                new Parser(source, ct).Read(prefix, (key, text) => Add(pack.Id, locale == language, key, text));
            } catch (Exception ex) when (ModArchive.BadFile(ex)) { /* Other entries are independent. */ }
        }
    }

    private void Add(string owner, bool requested, string key, string text)
    {
        if (key.Length > 1024 || string.IsNullOrWhiteSpace(text)) return;
        var path = key.ToLowerInvariant().Split('.');
        if (path.Length < 3 || path.Any(p => p is "npcs" or "buffs" or "projectiles")) return;
        int mods = Array.LastIndexOf(path, "mods");
        int ns = mods < 0 ? Array.FindIndex(path, p => p is "items" or "prefixes") : mods + 2;
        if (ns < 0 || ns > path.Length - 3) return;
        string? field = (path[ns], path[^1]) switch {
            ("items", "displayname") => "name", ("items", "tooltip") => "tip",
            ("items", "setbonus") => "bonus", ("prefixes", "displayname") => "prefix", _ => null
        };
        string target = mods < 0 ? owner : path[mods + 1];
        if (field == null || !fields.TryGetValue(target + "/" + path[^2], out var item)) return;
        // A translation pack must explicitly identify its target. Merge each field separately.
        int rank = (requested ? 2 : 0) + (target.Equals(owner, StringComparison.OrdinalIgnoreCase) ? 0 : 1);
        if (item.TryGetValue(field, out var prior) && prior.Rank > rank) return;
        int limit = field is "name" or "prefix" ? 192 : 4096;
        if (text.Length > limit) text = text[..limit];
        int delta = text.Length - (prior.Text?.Length ?? 0);
        if (delta > remaining) return;
        remaining -= delta;
        item[field] = (rank, text);
    }

    private sealed class Parser(string source, CancellationToken ct)
    {
        private int pos;
        private bool At(string token) => source.AsSpan(pos).StartsWith(token, StringComparison.Ordinal);
        private void Skip()
        {
            while (pos < source.Length) {
                if (char.IsWhiteSpace(source[pos]) || source[pos] is ',' or '\ufeff') pos++;
                else if (source[pos] == '#' || At("//")) Line();
                else if (At("/*")) {
                    int end = source.IndexOf("*/", pos + 2, StringComparison.Ordinal);
                    pos = end < 0 ? source.Length : end + 2;
                } else return;
            }
        }
        private string Line()
        {
            int begin = pos;
            while (pos < source.Length && source[pos] is not ('\n' or '\r')) pos++;
            return source[begin..Math.Min(pos, begin + 4096)].Trim().TrimEnd(',');
        }
        private string Quoted()
        {
            char quote = source[pos++];
            var result = new StringBuilder();
            while (pos < source.Length) {
                var c = source[pos++];
                if (c == quote) return result.ToString();
                if (c == '\\' && pos < source.Length) {
                    c = source[pos++];
                    if (c == 'u' && pos + 4 <= source.Length) {
                        c = (char)Convert.ToUInt16(source.Substring(pos, 4), 16);
                        pos += 4;
                    } else c = c switch { 'r' => '\r', 'n' => '\n', 't' => '\t', _ => c };
                }
                if (result.Length < 4096) result.Append(c);
            }
            return "";
        }
        internal void Read(string root, Action<string, string> add)
        {
            var stack = new Stack<string>();
            stack.Push(root);
            for (int n = 0; n < 150_000; n++) {
                if ((n & 127) == 0) ct.ThrowIfCancellationRequested();
                Skip();
                if (pos >= source.Length) break;
                if (source[pos] == '{') { pos++; continue; }
                if (source[pos] == '}') { if (stack.Count > 1) stack.Pop(); pos++; continue; }
                string key;
                if (source[pos] is '\'' or '"') key = Quoted();
                else {
                    int begin = pos;
                    while (pos < source.Length && source[pos] is not (':' or '\r' or '\n')) pos++;
                    if (pos - begin > 512) { Line(); continue; }
                    key = source[begin..pos].Trim();
                }
                while (pos < source.Length && source[pos] is ' ' or '\t') pos++;
                if (pos >= source.Length || source[pos] != ':') { Line(); continue; }
                pos++;
                Skip();
                if (pos >= source.Length || stack.Peek().Length + key.Length > 1024) return;
                string path = stack.Peek() + "." + key;
                if (source[pos] == '{' && !At("{$") && pos + 1 < source.Length && !char.IsDigit(source[pos + 1])) {
                    if (stack.Count >= 24) return;
                    stack.Push(path);
                    pos++;
                    continue;
                }
                string value;
                if (At("'''")) {
                    pos += 3;
                    int end = source.IndexOf("'''", pos, StringComparison.Ordinal);
                    if (end < 0) return;
                    var lines = source[pos..Math.Min(end, pos + 4096)].Replace("\r", "").Split('\n');
                    value = string.Join('\n', lines.Select(s => s.Trim())).Trim();
                    pos = end + 3;
                } else value = source[pos] is '\'' or '"' ? Quoted() : Line();
                add(path, value);
            }
        }
    }
}
