using System.Reflection.Metadata;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;

namespace MobileLauncher.Stores.ModConfigs;

internal static partial class TmodConfigInspector
{
    private static string ExtractHjsonFilePrefix(string path)
    {
        var file = Path.GetFileNameWithoutExtension(path.Replace('\\', '/'));
        var underscore = file.IndexOf('_');
        if (underscore > 0 && file[..underscore].Contains('-'))
            return file[(underscore + 1)..];
        if (file.StartsWith("Mods.", StringComparison.OrdinalIgnoreCase))
            return file;
        return "";
    }

    private static Dictionary<string, string> ParseHjsonFiles(List<(string Path, string Text)> files, string modName)
    {
        var map = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (var (filePath, text) in files)
        {
            var filePrefix = ExtractHjsonFilePrefix(filePath);
            var stack = new List<string>();
            if (!string.IsNullOrEmpty(filePrefix)) stack.Add(filePrefix);
            var baseDepth = stack.Count;
            bool inMultiline = false;
            string multilineDelim = "'''";
            string? multilineKey = null;
            string? pendingBlockKey = null;
            var multilineBuf = new StringBuilder();

            foreach (var rawLine in text.Split('\n'))
            {
                var line = rawLine.TrimEnd('\r');
                if (inMultiline)
                {
                    var endIdx = line.IndexOf(multilineDelim, StringComparison.Ordinal);
                    if (endIdx >= 0)
                    {
                        var before = line[..endIdx].Trim();
                        if (before.Length > 0) multilineBuf.AppendLine(before);
                        inMultiline = false;
                        if (multilineKey != null) map[multilineKey] = multilineBuf.ToString().Trim();
                        multilineKey = null;
                        multilineBuf.Clear();
                    }
                    else multilineBuf.AppendLine(line.Trim());
                    continue;
                }

                var trimmed = line.Trim();
                if (trimmed.Length == 0 || trimmed.StartsWith("//", StringComparison.Ordinal) || trimmed.StartsWith('#')) continue;

                if (pendingBlockKey != null)
                {
                    if (trimmed.StartsWith('{'))
                    {
                        stack.Add(pendingBlockKey);
                        pendingBlockKey = null;
                        if (trimmed.EndsWith('}') || trimmed.EndsWith("},", StringComparison.Ordinal))
                        {
                            if (stack.Count > baseDepth) stack.RemoveAt(stack.Count - 1);
                        }
                        continue;
                    }
                    pendingBlockKey = null;
                }

                if (trimmed == "}" || trimmed == "},")
                {
                    if (stack.Count > baseDepth) stack.RemoveAt(stack.Count - 1);
                    continue;
                }

                var match = HjsonKeyValue.Match(trimmed);
                if (!match.Success) continue;
                var key = match.Groups[1].Value;
                var rest = match.Groups[2].Value.Trim();

                if (rest.Length == 0)
                {
                    pendingBlockKey = key;
                    continue;
                }
                if (rest.StartsWith('{'))
                {
                    stack.Add(key);
                    if (rest.EndsWith('}') || rest.EndsWith("},", StringComparison.Ordinal))
                    {
                        if (stack.Count > baseDepth) stack.RemoveAt(stack.Count - 1);
                    }
                    continue;
                }
                if (rest.StartsWith("'''", StringComparison.Ordinal) || rest.StartsWith("\"\"\"", StringComparison.Ordinal))
                {
                    var delim = rest[..3];
                    var afterOpen = rest[3..];
                    var closeIdx = afterOpen.IndexOf(delim, StringComparison.Ordinal);
                    if (closeIdx >= 0)
                    {
                        var fullKeySingle = string.Join('.', stack.Append(key));
                        map[fullKeySingle] = afterOpen[..closeIdx].Trim();
                    }
                    else
                    {
                        inMultiline = true;
                        multilineDelim = delim;
                        multilineKey = string.Join('.', stack.Append(key));
                        multilineBuf.Clear();
                        if (afterOpen.Length > 0) multilineBuf.AppendLine(afterOpen);
                    }
                    continue;
                }

                var val = UnquoteHjsonValue(rest);
                var fullKey = string.Join('.', stack.Append(key));
                map[fullKey] = val;
            }
        }

        // Resolve $Mods... value indirections inside HJSON
        var keys = map.Keys.ToList();
        foreach (var k in keys)
        {
            var val = map[k];
            for (int hop = 0; hop < 4 && val.StartsWith('$') && !val.Contains(' '); hop++)
            {
                var target = val[1..];
                if (map.TryGetValue(target, out var resolved) || map.TryGetValue($"Mods.{modName}.{target}", out resolved))
                    val = resolved;
                else break;
            }
            map[k] = val;
        }
        return map;
    }

    private static string UnquoteHjsonValue(string raw)
    {
        var s = raw.Trim();
        if (s.EndsWith(',')) s = s[..^1].Trim();
        if (s.Length >= 2 && s[0] == '"' && s[^1] == '"')
            return s[1..^1].Replace("\\n", "\n").Replace("\\\"", "\"").Replace("\\\\", "\\");
        var commentIdx = s.IndexOf(" //", StringComparison.Ordinal);
        if (commentIdx > 0) s = s[..commentIdx].Trim();
        return s.Replace("\\n", "\n");
    }

    private static string? ResolveLoc(Dictionary<string, string> loc, string modName, string suffix)
    {
        if (loc.TryGetValue($"Mods.{modName}.{suffix}", out var v1)) return v1;
        if (loc.TryGetValue(suffix, out var v2)) return v2;
        return null;
    }

    private static string? ResolveAttributeText(Dictionary<string, string> loc, string modName, string? keyAttr, string? literalAttr)
    {
        if (!string.IsNullOrWhiteSpace(keyAttr))
        {
            var k = keyAttr.TrimStart('$');
            if (loc.TryGetValue(k, out var found)) return found;
            return ResolveLoc(loc, modName, k);
        }
        if (!string.IsNullOrWhiteSpace(literalAttr))
        {
            if (literalAttr.StartsWith('$'))
            {
                var k = literalAttr[1..];
                if (loc.TryGetValue(k, out var found)) return found;
                return ResolveLoc(loc, modName, k) ?? literalAttr;
            }
            return literalAttr;
        }
        return null;
    }

    private static string? ResolveHeaderText(Dictionary<string, string> loc, string modName, string rootClassName, string declClassName, string header)
    {
        if (header.StartsWith('$'))
        {
            var k = header[1..];
            if (loc.TryGetValue(k, out var f1)) return f1;
            return ResolveLoc(loc, modName, k);
        }
        return ResolveLoc(loc, modName, $"Configs.{rootClassName}.Headers.{header}")
            ?? (declClassName != rootClassName ? ResolveLoc(loc, modName, $"Configs.{declClassName}.Headers.{header}") : null)
            ?? ResolveLoc(loc, modName, $"Configs.Headers.{header}")
            ?? (header.Contains(' ') ? header : Humanize(header));
    }

    private static string CleanDisplay(string text)
    {
        if (string.IsNullOrEmpty(text)) return "";
        // Remove item/glyph tags first so nested [c/RRGGBB:text [i:123]] stays clean; preserve [c/RRGGBB:...] for rich UI color rendering.
        var cleaned = Regex.Replace(text, @"\[(?:i|g)(?:/[^\]]+)?\:[^\]]+\]", "", RegexOptions.IgnoreCase);
        cleaned = Regex.Replace(cleaned, @"\[(?:n|a):([^\]]*)\]", "$1", RegexOptions.IgnoreCase);
        return Regex.Replace(cleaned, @"[ \t]{2,}", " ").Trim();
    }

    private static string Humanize(string key)
    {
        var s = Regex.Replace(key, @"([a-z])([A-Z])", "$1 $2").Replace('_', ' ').Trim();
        return s.Length > 0 ? char.ToUpperInvariant(s[0]) + s[1..] : s;
    }

    private static (JsonObject? Saved, string? RawFallback) ReadConfig(string filePath)
    {
        var raw = File.ReadAllText(filePath, Encoding.UTF8);
        try
        {
            var node = JsonNode.Parse(raw, documentOptions: new JsonDocumentOptions
            {
                CommentHandling = JsonCommentHandling.Skip,
                AllowTrailingCommas = true,
                AllowDuplicateProperties = false,
            });
            if (node is JsonObject obj) return (obj, null);
        }
        catch (JsonException)
        {
            // Keep the source available for repair instead of offering a replacement draft.
        }
        return (null, raw);
    }

    private sealed class SimpleTypeProvider : ISignatureTypeProvider<string, object?>
    {
        public string GetPrimitiveType(PrimitiveTypeCode typeCode) => typeCode switch
        {
            PrimitiveTypeCode.Boolean => "System.Boolean",
            PrimitiveTypeCode.Byte => "System.Byte",
            PrimitiveTypeCode.SByte => "System.SByte",
            PrimitiveTypeCode.Int16 => "System.Int16",
            PrimitiveTypeCode.UInt16 => "System.UInt16",
            PrimitiveTypeCode.Int32 => "System.Int32",
            PrimitiveTypeCode.UInt32 => "System.UInt32",
            PrimitiveTypeCode.Int64 => "System.Int64",
            PrimitiveTypeCode.UInt64 => "System.UInt64",
            PrimitiveTypeCode.Single => "System.Single",
            PrimitiveTypeCode.Double => "System.Double",
            PrimitiveTypeCode.String => "System.String",
            PrimitiveTypeCode.Object => "System.Object",
            _ => typeCode.ToString(),
        };
        public string GetTypeFromDefinition(MetadataReader mr, TypeDefinitionHandle h, byte _) => GetFullTypeName(mr, mr.GetTypeDefinition(h));
        public string GetTypeFromReference(MetadataReader mr, TypeReferenceHandle h, byte _)
        {
            var tr = mr.GetTypeReference(h);
            var ns = mr.GetString(tr.Namespace);
            var n = mr.GetString(tr.Name);
            return string.IsNullOrEmpty(ns) ? n : $"{ns}.{n}";
        }
        public string GetSZArrayType(string elementType) => elementType + "[]";
        public string GetArrayType(string elementType, ArrayShape shape) => elementType + "[]";
        public string GetByReferenceType(string elementType) => elementType + "&";
        public string GetPointerType(string elementType) => elementType + "*";
        public string GetGenericInstantiation(string genericType, System.Collections.Immutable.ImmutableArray<string> typeArguments) =>
            $"{genericType.Split('`')[0]}<{string.Join(",", typeArguments)}>";
        public string GetGenericMethodParameter(object? ctx, int index) => $"!!{index}";
        public string GetGenericTypeParameter(object? ctx, int index) => $"!{index}";
        public string GetModifiedType(string modifier, string unmodifiedType, bool isRequired) => unmodifiedType;
        public string GetPinnedType(string elementType) => elementType;
        public string GetFunctionPointerType(MethodSignature<string> signature) => "fnptr";
        public string GetTypeFromSpecification(MetadataReader mr, object? ctx, TypeSpecificationHandle h, byte _) => "spec";
    }
}
