using System.Buffers.Binary;
using System.IO.Compression;
using System.Reflection;
using System.Reflection.Metadata;
using System.Reflection.Metadata.Ecma335;
using System.Reflection.PortableExecutable;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;

namespace MobileLauncher.Stores;

/// <summary>
/// Safely inspects a .tmod archive's compiled assembly metadata, .ctor IL field initializers,
/// and HJSON localization without loading or executing any mod code, producing the in-game
/// ModConfig schema (DisplayName, Scope, declaration-ordered Headers/Labels/Tooltips,
/// DefaultValues + C# initializers, Range/Slider/Increment, Enums with localized labels,
/// Color, and nested config objects) merged with any saved ModConfigs/*.json overrides on disk.
/// </summary>
internal static class TmodConfigInspector
{
    private const int MaxEntryBytes = 48 * 1024 * 1024;
    private static readonly Regex HjsonKeyValue = new(@"^\s*""?([A-Za-z0-9_.$@-]+)""?\s*:\s*(.*)$", RegexOptions.Compiled);
    private static readonly Regex BackingFieldRegex = new(@"^<(.+)>k__BackingField$", RegexOptions.Compiled);

    internal static JsonObject InspectMod(string tmodPath, string modConfigsDir, string? languageTag)
    {
        if (string.IsNullOrWhiteSpace(tmodPath) || !File.Exists(tmodPath))
            throw new FileNotFoundException("找不到模组 .tmod 文件");

        var (modName, dllBytes, hjsonEntries) = ReadTmodPayload(tmodPath, languageTag);
        var localization = ParseHjsonFiles(hjsonEntries, modName);

        var configs = new JsonArray();
        var matchedFiles = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

        if (dllBytes is { Length: > 64 })
        {
            var inspected = InspectAssemblyConfigs(dllBytes, modName, localization, modConfigsDir);
            foreach (var cfg in inspected)
            {
                var fn = cfg["fileName"]?.GetValue<string>();
                if (!string.IsNullOrEmpty(fn)) matchedFiles.Add(fn);
                configs.Add(cfg);
            }
        }

        // Also include any saved ModConfigs/<ModName>_*.json files on disk not covered by assembly scan.
        if (Directory.Exists(modConfigsDir))
        {
            foreach (var file in Directory.GetFiles(modConfigsDir, "*.json").OrderBy(f => f, StringComparer.OrdinalIgnoreCase))
            {
                var name = Path.GetFileName(file);
                var baseName = Path.GetFileNameWithoutExtension(name);
                var prefix = baseName.Split('_')[0];
                if (!prefix.Equals(modName, StringComparison.OrdinalIgnoreCase) &&
                    !baseName.Equals(modName, StringComparison.OrdinalIgnoreCase))
                    continue;
                if (!matchedFiles.Add(name)) continue;

                var (saved, rawFallback) = ReadConfig(file);
                var fields = new JsonArray();
                if (saved != null)
                {
                    foreach (var kv in saved)
                        fields.Add(FieldFromJsonValue(kv.Key, kv.Value));
                }
                configs.Add(new JsonObject
                {
                    ["className"] = baseName.Contains('_') ? baseName[(baseName.IndexOf('_') + 1)..] : baseName,
                    ["fileName"] = name,
                    ["displayName"] = Humanize(baseName.Contains('_') ? baseName[(baseName.IndexOf('_') + 1)..] : baseName),
                    ["scope"] = "ClientSide",
                    ["existsOnDisk"] = true,
                    ["fromAssembly"] = false,
                    ["fields"] = fields,
                    ["rawOnly"] = rawFallback != null,
                    ["rawJson"] = rawFallback ?? saved!.ToJsonString(new JsonSerializerOptions { WriteIndented = true })
                });
            }
        }

        return new JsonObject
        {
            ["modName"] = modName,
            ["configs"] = configs,
        };
    }

    private static (string ModName, byte[]? DllBytes, List<(string Path, string Text)> Hjson) ReadTmodPayload(string tmodPath, string? langTag)
    {
        using var fs = File.OpenRead(tmodPath);
        using var br = new BinaryReader(fs, Encoding.UTF8, leaveOpen: false);

        var magic = br.ReadBytes(4);
        if (Encoding.ASCII.GetString(magic) != "TMOD")
            throw new InvalidDataException("无效的 .tmod 文件头");
        _ = br.ReadString(); // loader version
        fs.Seek(20 + 256, SeekOrigin.Current); // sha1 + sig
        var dataLength = br.ReadInt32();
        if (dataLength < 0) throw new InvalidDataException("无效的 .tmod 长度");
        var modName = br.ReadString();
        _ = br.ReadString(); // mod version
        var count = br.ReadInt32();
        if (count is < 1 or > 150_000) throw new InvalidDataException("无效的 .tmod 文件表");

        var entries = new List<(string Name, int Unpacked, int Packed, long Offset)>(count);
        long offset = 0;
        for (int i = 0; i < count; i++)
        {
            var name = br.ReadString();
            var unpacked = br.ReadInt32();
            var packed = br.ReadInt32();
            entries.Add((name, unpacked, packed, offset));
            offset += packed;
        }
        var dataStart = fs.Position;

        byte[]? dllBytes = null;
        var dllTarget = modName + ".dll";
        var dllEntry = entries.FirstOrDefault(e => e.Name.Equals(dllTarget, StringComparison.OrdinalIgnoreCase))
            is { Unpacked: > 0 } exact
            ? exact
            : entries.FirstOrDefault(e => e.Name.EndsWith(".dll", StringComparison.OrdinalIgnoreCase) && !e.Name.Contains('/'));
        if (dllEntry.Unpacked > 0 && dllEntry.Unpacked <= MaxEntryBytes && dllEntry.Packed <= MaxEntryBytes)
            dllBytes = ExtractEntry(fs, dataStart, dllEntry.Offset, dllEntry.Unpacked, dllEntry.Packed);

        var wantedCulture = MapLocaleToTmlCulture(langTag);
        var hjsonList = new List<(string Path, string Text)>();

        void CollectCulture(string prefix)
        {
            foreach (var e in entries)
            {
                if (!e.Name.EndsWith(".hjson", StringComparison.OrdinalIgnoreCase)) continue;
                var normalized = e.Name.Replace('\\', '/');
                var file = Path.GetFileName(normalized);
                var inCultureFolder = normalized.Contains($"/{prefix}/", StringComparison.OrdinalIgnoreCase)
                    || normalized.StartsWith($"{prefix}/", StringComparison.OrdinalIgnoreCase);
                var startsWithCulture = file.StartsWith(prefix, StringComparison.OrdinalIgnoreCase);
                if (!inCultureFolder && !startsWithCulture) continue;
                if (e.Unpacked is <= 0 or > 4 * 1024 * 1024) continue;
                try
                {
                    var raw = ExtractEntry(fs, dataStart, e.Offset, e.Unpacked, e.Packed);
                    hjsonList.Add((normalized, Encoding.UTF8.GetString(raw)));
                }
                catch { /* skip malformed localization file */ }
            }
        }

        CollectCulture("en-US");
        if (!string.IsNullOrEmpty(wantedCulture) && !wantedCulture.Equals("en-US", StringComparison.OrdinalIgnoreCase))
            CollectCulture(wantedCulture);

        return (modName, dllBytes, hjsonList);
    }

    private static byte[] ExtractEntry(FileStream fs, long dataStart, long offset, int unpacked, int packed)
    {
        fs.Seek(dataStart + offset, SeekOrigin.Begin);
        var raw = new byte[packed];
        fs.ReadExactly(raw, 0, packed);
        if (unpacked == packed) return raw;
        using var ms = new MemoryStream(raw);
        using var deflate = new DeflateStream(ms, CompressionMode.Decompress);
        var output = new byte[unpacked];
        var total = 0;
        while (total < unpacked)
        {
            var n = deflate.Read(output, total, unpacked - total);
            if (n <= 0) break;
            total += n;
        }
        return output;
    }

    private static string MapLocaleToTmlCulture(string? lang)
    {
        var l = (lang ?? "").Trim().ToLowerInvariant();
        if (l.StartsWith("zh")) return "zh-Hans";
        if (l.StartsWith("ru")) return "ru-RU";
        if (l.StartsWith("es")) return "es-ES";
        if (l.StartsWith("pt")) return "pt-BR";
        if (l.StartsWith("fr")) return "fr-FR";
        if (l.StartsWith("de")) return "de-DE";
        if (l.StartsWith("it")) return "it-IT";
        if (l.StartsWith("pl")) return "pl-PL";
        return "en-US";
    }

    private sealed class AssemblyContext
    {
        public required PEReader Pe { get; init; }
        public required MetadataReader Mr { get; init; }
        public required string ModName { get; init; }
        public required Dictionary<string, string> Loc { get; init; }
        public required Dictionary<TypeDefinitionHandle, TypeDefinition> TypeByHandle { get; init; }
        public required Dictionary<string, TypeDefinitionHandle> TypeByFullName { get; init; }
        public required Dictionary<string, List<(string Name, long Value)>> EnumMembers { get; init; }
        public required Dictionary<string, string> EnumUnderlying { get; init; }
        public required SimpleTypeProvider Decoder { get; init; }
    }

    private static List<JsonObject> InspectAssemblyConfigs(
        byte[] dllBytes,
        string modName,
        Dictionary<string, string> loc,
        string modConfigsDir)
    {
        var result = new List<JsonObject>();
        using var ms = new MemoryStream(dllBytes, writable: false);
        using var pe = new PEReader(ms);
        if (!pe.HasMetadata) return result;
        var mr = pe.GetMetadataReader();
        var decoder = new SimpleTypeProvider();

        var typeByHandle = new Dictionary<TypeDefinitionHandle, TypeDefinition>();
        var typeByFullName = new Dictionary<string, TypeDefinitionHandle>(StringComparer.Ordinal);
        var enumMembers = new Dictionary<string, List<(string Name, long Value)>>(StringComparer.Ordinal);
        var enumUnderlying = new Dictionary<string, string>(StringComparer.Ordinal);

        foreach (var th in mr.TypeDefinitions)
        {
            var td = mr.GetTypeDefinition(th);
            typeByHandle[th] = td;
            var full = GetFullTypeName(mr, td);
            if (!string.IsNullOrEmpty(full)) typeByFullName[full] = th;

            var baseName = GetTypeName(mr, td.BaseType);
            if (baseName == "System.Enum")
            {
                var members = new List<(string Name, long Value)>();
                var underlying = "System.Int32";
                foreach (var fh in td.GetFields())
                {
                    var fd = mr.GetFieldDefinition(fh);
                    if ((fd.Attributes & FieldAttributes.SpecialName) != 0 && mr.GetString(fd.Name) == "value__")
                    {
                        try { underlying = fd.DecodeSignature(decoder, null); } catch { }
                        continue;
                    }
                    if ((fd.Attributes & FieldAttributes.Static) == 0 || (fd.Attributes & FieldAttributes.Literal) == 0) continue;
                    var mName = mr.GetString(fd.Name);
                    long val = ReadConstantLong(mr, fd.GetDefaultValue());
                    members.Add((mName, val));
                }
                enumMembers[full] = members;
                enumUnderlying[full] = underlying;
            }
        }

        var ctx = new AssemblyContext
        {
            Pe = pe,
            Mr = mr,
            ModName = modName,
            Loc = loc,
            TypeByHandle = typeByHandle,
            TypeByFullName = typeByFullName,
            EnumMembers = enumMembers,
            EnumUnderlying = enumUnderlying,
            Decoder = decoder,
        };

        bool IsModConfig(TypeDefinitionHandle th, int depth = 0)
        {
            if (depth > 8 || !typeByHandle.TryGetValue(th, out var td)) return false;
            var baseHandle = td.BaseType;
            if (baseHandle.IsNil) return false;
            var baseFull = GetTypeName(mr, baseHandle);
            if (baseFull == "Terraria.ModLoader.Config.ModConfig" || baseFull.EndsWith(".ModConfig", StringComparison.Ordinal))
                return true;
            if (baseHandle.Kind == HandleKind.TypeDefinition)
                return IsModConfig((TypeDefinitionHandle)baseHandle, depth + 1);
            return false;
        }

        foreach (var th in mr.TypeDefinitions)
        {
            var td = typeByHandle[th];
            if ((td.Attributes & TypeAttributes.Abstract) != 0) continue;
            if (!IsModConfig(th)) continue;

            var className = mr.GetString(td.Name);
            if (className.StartsWith('<')) continue;

            var scope = DetectConfigScope(pe, mr, td);
            var fileName = $"{modName}_{className}.json";
            var filePath = Path.Combine(modConfigsDir, fileName);
            var existsOnDisk = File.Exists(filePath);
            var (savedJson, rawFallback) = existsOnDisk ? ReadConfig(filePath) : default;

            var displayName = ResolveLoc(loc, modName, $"Configs.{className}.DisplayName")
                ?? Humanize(className);

            var (fieldsOut, mergedObj) = InspectTypeMembers(ctx, th, className, savedJson, depth: 0);

            result.Add(new JsonObject
            {
                ["className"] = className,
                ["fileName"] = fileName,
                ["displayName"] = CleanDisplay(displayName),
                ["scope"] = scope,
                ["existsOnDisk"] = existsOnDisk,
                ["fromAssembly"] = true,
                ["fields"] = fieldsOut,
                ["rawOnly"] = rawFallback != null,
                ["rawJson"] = rawFallback ?? mergedObj.ToJsonString(new JsonSerializerOptions { WriteIndented = true }),
            });
        }

        return result;
    }

    private static (JsonArray Fields, JsonObject Merged) InspectTypeMembers(
        AssemblyContext ctx,
        TypeDefinitionHandle th,
        string rootClassName,
        JsonObject? savedJson,
        int depth)
    {
        var mr = ctx.Mr;
        var chain = new List<(TypeDefinitionHandle Handle, TypeDefinition Td, string Name)>();
        var cur = th;
        for (int d = 0; d < 8 && ctx.TypeByHandle.TryGetValue(cur, out var curTd); d++)
        {
            chain.Add((cur, curTd, mr.GetString(curTd.Name)));
            if (curTd.BaseType.Kind == HandleKind.TypeDefinition)
                cur = (TypeDefinitionHandle)curTd.BaseType;
            else break;
        }
        chain.Reverse();

        // Extract C# field/property initializers from each class's parameterless .ctor IL
        var ctorDefaults = new Dictionary<string, object?>(StringComparer.Ordinal);
        foreach (var (_, ctd, _) in chain)
            ScanConstructorDefaults(ctx.Pe, mr, ctd, ctorDefaults);

        var fieldsOut = new JsonArray();
        var mergedObj = new JsonObject();
        var seenNames = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

        foreach (var (_, ctd, declClassName) in chain)
        {
            // Index public instance read-write properties so auto-properties emit in exact field declaration order!
            var propMap = new Dictionary<string, (PropertyDefinition Pd, PropertyDefinitionHandle Handle)>(StringComparer.Ordinal);
            var propOrder = new List<string>();
            foreach (var ph in ctd.GetProperties())
            {
                var pd = mr.GetPropertyDefinition(ph);
                var propName = mr.GetString(pd.Name);
                if (propName is "Mode" or "Mod" or "Name" or "FullName" or "Item") continue;
                var acc = pd.GetAccessors();
                if (acc.Getter.IsNil || acc.Setter.IsNil) continue;
                var getter = mr.GetMethodDefinition(acc.Getter);
                var setter = mr.GetMethodDefinition(acc.Setter);
                if ((getter.Attributes & MethodAttributes.Public) == 0 || (getter.Attributes & MethodAttributes.Static) != 0) continue;
                if ((setter.Attributes & MethodAttributes.Public) == 0) continue;
                if (propMap.TryAdd(propName, (pd, ph))) propOrder.Add(propName);
            }
            var emittedProps = new HashSet<string>(StringComparer.Ordinal);

            // Walk fields in exact C# declaration order, emitting auto-properties in place at their backing field!
            foreach (var fh in ctd.GetFields())
            {
                var fd = mr.GetFieldDefinition(fh);
                if ((fd.Attributes & FieldAttributes.Static) != 0) continue;
                var rawName = mr.GetString(fd.Name);

                var backingMatch = BackingFieldRegex.Match(rawName);
                if (backingMatch.Success)
                {
                    var propName = backingMatch.Groups[1].Value;
                    if (propMap.TryGetValue(propName, out var propEntry) && emittedProps.Add(propName))
                    {
                        var fieldAttrs = ReadMemberAttributes(ctx, fd.GetCustomAttributes());
                        var propAttrs = ReadMemberAttributes(ctx, propEntry.Pd.GetCustomAttributes());
                        var mergedAttrs = MergeAttrs(propAttrs, fieldAttrs);
                        if (mergedAttrs.JsonIgnore) continue;
                        var jsonName = mergedAttrs.JsonPropertyName ?? propName;
                        if (!seenNames.Add(jsonName)) continue;

                        if (mergedAttrs.DefaultValue == null)
                        {
                            if (ctorDefaults.TryGetValue(rawName, out var bv)) mergedAttrs.DefaultValue = bv;
                            else if (ctorDefaults.TryGetValue(propName, out var pv)) mergedAttrs.DefaultValue = pv;
                        }
                        var propSig = propEntry.Pd.DecodeSignature(ctx.Decoder, null);
                        AddConfigField(ctx, fieldsOut, mergedObj, rootClassName, declClassName, propName, jsonName, propSig.ReturnType, mergedAttrs, savedJson, depth);
                    }
                    continue;
                }

                if ((fd.Attributes & FieldAttributes.Public) == 0) continue;
                if (rawName.StartsWith('<')) continue;

                var attrs = ReadMemberAttributes(ctx, fd.GetCustomAttributes());
                if (attrs.JsonIgnore) continue;
                var fJsonName = attrs.JsonPropertyName ?? rawName;
                if (!seenNames.Add(fJsonName)) continue;

                if (attrs.DefaultValue == null && ctorDefaults.TryGetValue(rawName, out var initVal))
                    attrs.DefaultValue = initVal;

                var typeSig = fd.DecodeSignature(ctx.Decoder, null);
                AddConfigField(ctx, fieldsOut, mergedObj, rootClassName, declClassName, rawName, fJsonName, typeSig, attrs, savedJson, depth);
            }

            // Emit any remaining manual-backing public properties not already emitted
            foreach (var propName in propOrder)
            {
                if (!emittedProps.Add(propName)) continue;
                var (pd, _) = propMap[propName];
                var attrs = ReadMemberAttributes(ctx, pd.GetCustomAttributes());
                if (attrs.JsonIgnore) continue;
                var jsonName = attrs.JsonPropertyName ?? propName;
                if (!seenNames.Add(jsonName)) continue;

                if (attrs.DefaultValue == null && ctorDefaults.TryGetValue(propName, out var pv))
                    attrs.DefaultValue = pv;

                var propSig = pd.DecodeSignature(ctx.Decoder, null);
                AddConfigField(ctx, fieldsOut, mergedObj, rootClassName, declClassName, propName, jsonName, propSig.ReturnType, attrs, savedJson, depth);
            }
        }

        // Preserve any extra keys already present in the saved JSON file so we never destroy data on save
        if (savedJson != null)
        {
            foreach (var kv in savedJson)
            {
                if (!seenNames.Contains(kv.Key))
                    mergedObj[kv.Key] = kv.Value?.DeepClone();
            }
        }

        return (fieldsOut, mergedObj);
    }

    private static void AddConfigField(
        AssemblyContext ctx,
        JsonArray fieldsOut,
        JsonObject mergedObj,
        string rootClassName,
        string declClassName,
        string memberName,
        string jsonName,
        string typeName,
        MemberAttrs attrs,
        JsonObject? savedJson,
        int depth)
    {
        var loc = ctx.Loc;
        var modName = ctx.ModName;

        var label = ResolveAttributeText(loc, modName, attrs.LabelKey, attrs.LabelLiteral)
            ?? ResolveLoc(loc, modName, $"Configs.{rootClassName}.{memberName}.Label")
            ?? (declClassName != rootClassName ? ResolveLoc(loc, modName, $"Configs.{declClassName}.{memberName}.Label") : null)
            ?? Humanize(memberName);
        var tooltip = ResolveAttributeText(loc, modName, attrs.TooltipKey, attrs.TooltipLiteral)
            ?? ResolveLoc(loc, modName, $"Configs.{rootClassName}.{memberName}.Tooltip")
            ?? (declClassName != rootClassName ? ResolveLoc(loc, modName, $"Configs.{declClassName}.{memberName}.Tooltip") : null)
            ?? "";
        var header = !string.IsNullOrWhiteSpace(attrs.Header)
            ? (ResolveHeaderText(loc, modName, rootClassName, declClassName, attrs.Header!) ?? Humanize(attrs.Header!.Split('.').Last()))
            : "";

        JsonNode? savedNode = null;
        var hasSavedValue = savedJson?.TryGetPropertyValue(jsonName, out savedNode) == true;
        string kind;
        JsonNode? defaultVal;
        JsonArray? enumOpts = null;
        JsonArray? enumLabels = null;
        JsonArray? nestedFields = null;
        bool isFloat = false;

        if (typeName == "System.Boolean")
        {
            kind = "bool";
            bool defBool = attrs.DefaultValue switch
            {
                bool b => b,
                int i => i != 0,
                long l => l != 0,
                _ => false,
            };
            defaultVal = JsonValue.Create(defBool);
        }
        else if (typeName is "System.Int32" or "System.Int64" or "System.Int16" or "System.Byte" or "System.UInt32" or "System.UInt16" or "System.SByte")
        {
            kind = "int";
            long d = attrs.DefaultValue switch
            {
                int i => i, long l => l, short s => s, ushort us => us, byte by => by, sbyte sb => sb, uint u => u, float f => (long)f, double db => (long)db, _ => 0L
            };
            defaultVal = JsonValue.Create(d);
        }
        else if (typeName is "System.Single" or "System.Double" or "System.Decimal")
        {
            kind = "float";
            isFloat = true;
            double d = attrs.DefaultValue switch
            {
                float f => Math.Round(f, 4), double db => Math.Round(db, 4), int i => i, long l => l, byte b => b, _ => 0.0
            };
            defaultVal = JsonValue.Create(d);
        }
        else if (typeName == "System.String")
        {
            kind = "string";
            defaultVal = JsonValue.Create(attrs.DefaultValue?.ToString() ?? "");
        }
        else if (typeName == "Microsoft.Xna.Framework.Color")
        {
            kind = "color";
            defaultVal = ParseDefaultColor(attrs.DefaultValue);
        }
        else if (ctx.EnumMembers.TryGetValue(typeName, out var members) && members.Count > 0)
        {
            kind = "enum";
            var enumShort = typeName.Contains('.') ? typeName[(typeName.LastIndexOf('.') + 1)..] : typeName;
            enumOpts = new JsonArray();
            enumLabels = new JsonArray();
            foreach (var (mName, _) in members)
            {
                enumOpts.Add(mName);
                var mLabel = ResolveLoc(loc, modName, $"Configs.{enumShort}.{mName}.Label")
                    ?? Humanize(mName);
                enumLabels.Add(CleanDisplay(mLabel));
            }
            string defEnum = members[0].Name;
            if (attrs.DefaultValue is string s && members.Any(m => m.Name.Equals(s, StringComparison.OrdinalIgnoreCase)))
                defEnum = members.First(m => m.Name.Equals(s, StringComparison.OrdinalIgnoreCase)).Name;
            else if (TryToLong(attrs.DefaultValue, out var lv))
            {
                var matched = members.FirstOrDefault(m => m.Value == lv);
                if (!string.IsNullOrEmpty(matched.Name)) defEnum = matched.Name;
            }
            defaultVal = JsonValue.Create(defEnum);
        }
        else if (typeName.EndsWith("[]", StringComparison.Ordinal) ||
                 typeName.StartsWith("System.Collections.Generic.List<", StringComparison.Ordinal) ||
                 typeName.StartsWith("System.Collections.Generic.HashSet<", StringComparison.Ordinal))
        {
            kind = "array";
            defaultVal = new JsonArray();
        }
        else if (depth < 2 && ctx.TypeByFullName.TryGetValue(typeName, out var nestedHandle))
        {
            var nestedShort = typeName.Contains('.') ? typeName[(typeName.LastIndexOf('.') + 1)..] : typeName;
            var savedNested = savedNode as JsonObject;
            var (nFields, nMerged) = InspectTypeMembers(ctx, nestedHandle, nestedShort, savedNested, depth + 1);
            if (nFields.Count > 0)
            {
                kind = "nested";
                nestedFields = nFields;
                defaultVal = nMerged.DeepClone();
            }
            else
            {
                kind = "object";
                defaultVal = savedNested?.DeepClone() ?? new JsonObject();
            }
        }
        else
        {
            kind = "object";
            defaultVal = new JsonObject();
        }

        // Only a saved object participates in the nested merge above. A present null is an override.
        var effective = hasSavedValue && !(kind == "nested" && savedNode is JsonObject)
            ? savedNode
            : defaultVal;

        if (kind == "enum" && effective is JsonValue jv && jv.TryGetValue<long>(out var numVal) &&
            ctx.EnumMembers.TryGetValue(typeName, out var ems))
        {
            var found = ems.FirstOrDefault(m => m.Value == numVal);
            if (!string.IsNullOrEmpty(found.Name)) effective = JsonValue.Create(found.Name);
        }

        mergedObj[jsonName] = effective?.DeepClone();

        var fieldObj = new JsonObject
        {
            ["key"] = jsonName,
            ["label"] = CleanDisplay(label),
            ["tooltip"] = CleanDisplay(tooltip),
            ["header"] = CleanDisplay(header),
            ["kind"] = kind,
            ["value"] = effective?.DeepClone(),
            ["defaultValue"] = defaultVal?.DeepClone(),
            ["reloadRequired"] = attrs.ReloadRequired,
        };
        if (attrs.HasRange)
        {
            fieldObj["min"] = isFloat ? Math.Round(attrs.Min, 4) : Math.Round(attrs.Min);
            fieldObj["max"] = isFloat ? Math.Round(attrs.Max, 4) : Math.Round(attrs.Max);
            fieldObj["slider"] = attrs.ExplicitSlider || (attrs.Max - attrs.Min <= 10_000);
        }
        if (attrs.Increment > 0) fieldObj["step"] = Math.Round(attrs.Increment, 4);
        if (enumOpts != null) fieldObj["enumValues"] = enumOpts;
        if (enumLabels != null) fieldObj["enumLabels"] = enumLabels;
        if (nestedFields != null) fieldObj["nestedFields"] = nestedFields;
        fieldsOut.Add(fieldObj);
    }

    private static JsonObject ParseDefaultColor(object? raw)
    {
        if (raw is int[] rgba && rgba.Length >= 3)
        {
            return new JsonObject
            {
                ["R"] = Math.Clamp(rgba[0], 0, 255),
                ["G"] = Math.Clamp(rgba[1], 0, 255),
                ["B"] = Math.Clamp(rgba[2], 0, 255),
                ["A"] = rgba.Length >= 4 ? Math.Clamp(rgba[3], 0, 255) : 255,
            };
        }
        if (raw is string s)
        {
            var parts = s.Split(',').Select(p => int.TryParse(p.Trim(), out var v) ? Math.Clamp(v, 0, 255) : -1).ToArray();
            if (parts.Length >= 3 && parts[0] >= 0 && parts[1] >= 0 && parts[2] >= 0)
            {
                return new JsonObject
                {
                    ["R"] = parts[0],
                    ["G"] = parts[1],
                    ["B"] = parts[2],
                    ["A"] = parts.Length >= 4 && parts[3] >= 0 ? parts[3] : 255,
                };
            }
        }
        return new JsonObject { ["R"] = 255, ["G"] = 255, ["B"] = 255, ["A"] = 255 };
    }

    /// <summary>
    /// Walks the parameterless .ctor IL of a config class to recover C# field/property initializers
    /// like `public bool Enabled = true;`, `public float Scale = 1.5f;`, or `public Color Tint = new Color(10, 20, 30);`.
    /// </summary>
    private static void ScanConstructorDefaults(
        PEReader pe,
        MetadataReader mr,
        TypeDefinition td,
        Dictionary<string, object?> defaults)
    {
        foreach (var mh in td.GetMethods())
        {
            var md = mr.GetMethodDefinition(mh);
            if (mr.GetString(md.Name) != ".ctor" || md.RelativeVirtualAddress == 0) continue;
            // Parameterless constructor only
            if (md.GetParameters().Count > 0) continue;

            byte[]? il;
            try { il = pe.GetMethodBody(md.RelativeVirtualAddress).GetILBytes(); }
            catch { continue; }
            if (il is null || il.Length == 0) continue;

            bool afterThis = false;
            var pushed = new List<object?>();
            int pc = 0;

            while (pc < il.Length)
            {
                byte op = il[pc++];
                if (op == 0xFE)
                {
                    if (pc >= il.Length) break;
                    byte op2 = il[pc++];
                    pc += TwoByteOperandSize(op2);
                    afterThis = false;
                    pushed.Clear();
                    continue;
                }

                switch (op)
                {
                    case 0x00: // nop
                        continue;
                    case 0x02: // ldarg.0 (this)
                        afterThis = true;
                        pushed.Clear();
                        continue;
                    case 0x14: // ldnull
                        if (afterThis) pushed.Add(null);
                        continue;
                    case >= 0x15 and <= 0x1E: // ldc.i4.m1 .. ldc.i4.8
                        if (afterThis) pushed.Add((int)(op - 0x16));
                        continue;
                    case 0x1F: // ldc.i4.s
                        if (pc < il.Length)
                        {
                            int val = (sbyte)il[pc++];
                            if (afterThis) pushed.Add(val);
                        }
                        continue;
                    case 0x20: // ldc.i4
                        if (pc + 4 <= il.Length)
                        {
                            int val = BinaryPrimitives.ReadInt32LittleEndian(il.AsSpan(pc, 4));
                            pc += 4;
                            if (afterThis) pushed.Add(val);
                        }
                        continue;
                    case 0x21: // ldc.i8
                        if (pc + 8 <= il.Length)
                        {
                            long val = BinaryPrimitives.ReadInt64LittleEndian(il.AsSpan(pc, 8));
                            pc += 8;
                            if (afterThis) pushed.Add(val);
                        }
                        continue;
                    case 0x22: // ldc.r4
                        if (pc + 4 <= il.Length)
                        {
                            float val = BinaryPrimitives.ReadSingleLittleEndian(il.AsSpan(pc, 4));
                            pc += 4;
                            if (afterThis) pushed.Add(val);
                        }
                        continue;
                    case 0x23: // ldc.r8
                        if (pc + 8 <= il.Length)
                        {
                            double val = BinaryPrimitives.ReadDoubleLittleEndian(il.AsSpan(pc, 8));
                            pc += 8;
                            if (afterThis) pushed.Add(val);
                        }
                        continue;
                    case 0x72: // ldstr
                        if (pc + 4 <= il.Length)
                        {
                            int token = BinaryPrimitives.ReadInt32LittleEndian(il.AsSpan(pc, 4));
                            pc += 4;
                            if (afterThis)
                            {
                                try { pushed.Add(mr.GetUserString(MetadataTokens.UserStringHandle(token & 0x00FFFFFF))); }
                                catch { pushed.Clear(); afterThis = false; }
                            }
                        }
                        continue;
                    case 0x73: // newobj (capture Color(r,g,b[,a]))
                        if (pc + 4 <= il.Length)
                        {
                            int token = BinaryPrimitives.ReadInt32LittleEndian(il.AsSpan(pc, 4));
                            pc += 4;
                            if (afterThis && pushed.Count is 3 or 4 && TryResolveColorCtor(mr, token) &&
                                pushed.All(v => v is int))
                            {
                                var rgba = pushed.Select(v => (int)v!).ToArray();
                                pushed.Clear();
                                pushed.Add(rgba);
                            }
                            else
                            {
                                afterThis = false;
                                pushed.Clear();
                            }
                        }
                        continue;
                    case 0x7D: // stfld
                        if (pc + 4 <= il.Length)
                        {
                            int token = BinaryPrimitives.ReadInt32LittleEndian(il.AsSpan(pc, 4));
                            pc += 4;
                            if (afterThis && pushed.Count == 1)
                            {
                                var fieldName = TryResolveFieldName(mr, token);
                                if (!string.IsNullOrEmpty(fieldName))
                                    defaults[fieldName] = pushed[0];
                            }
                            afterThis = false;
                            pushed.Clear();
                        }
                        continue;
                    case 0x28: // call
                    case 0x6F: // callvirt
                        if (pc + 4 <= il.Length)
                        {
                            int token = BinaryPrimitives.ReadInt32LittleEndian(il.AsSpan(pc, 4));
                            pc += 4;
                            if (afterThis && pushed.Count == 1)
                            {
                                var methodName = TryResolveMethodName(mr, token);
                                if (methodName != null && methodName.StartsWith("set_", StringComparison.Ordinal))
                                    defaults[methodName[4..]] = pushed[0];
                            }
                            afterThis = false;
                            pushed.Clear();
                        }
                        continue;
                    case 0x45: // switch
                        if (pc + 4 <= il.Length)
                        {
                            uint count = BinaryPrimitives.ReadUInt32LittleEndian(il.AsSpan(pc, 4));
                            pc += 4 + (int)(count * 4);
                        }
                        afterThis = false;
                        pushed.Clear();
                        continue;
                    default:
                        pc += SingleByteOperandSize(op);
                        // Conversion opcodes (conv.i4 / conv.r4 / conv.r8) keep the value on stack
                        if (op is not (0x67 or 0x68 or 0x69 or 0x6A or 0x6B or 0x6C or 0x6D or 0x6E))
                        {
                            afterThis = false;
                            pushed.Clear();
                        }
                        continue;
                }
            }
        }
    }

    private static int SingleByteOperandSize(byte op) => op switch
    {
        // 1-byte operand (short branch, short var/arg, ldc.i4.s)
        >= 0x0E and <= 0x13 => 1,
        0x1F => 1,
        >= 0x2B and <= 0x37 => 1,
        0xDE => 1,
        // 4-byte operand (int32, float, branch, tokens)
        0x20 or 0x22 => 4,
        0x27 or 0x28 or 0x29 => 4,
        >= 0x38 and <= 0x44 => 4,
        0x6F or 0x70 or 0x71 or 0x72 or 0x73 or 0x74 or 0x75 => 4,
        >= 0x79 and <= 0x81 => 4,
        0x8C or 0x8D or 0x8F or 0xA3 or 0xA4 or 0xA5 or 0xC2 or 0xC6 or 0xD0 or 0xDD => 4,
        // 8-byte operand (int64, double)
        0x21 or 0x23 => 8,
        // 0-byte operand
        _ => 0,
    };

    private static int TwoByteOperandSize(byte op2) => op2 switch
    {
        0x06 or 0x07 or 0x15 or 0x16 or 0x1C => 4, // ldftn, ldvirtftn, initobj, constrained, sizeof
        >= 0x09 and <= 0x0E => 2, // ldarg, ldarga, starg, ldloc, ldloca, stloc
        0x12 => 1, // unaligned.
        _ => 0,
    };

    private static string? TryResolveFieldName(MetadataReader mr, int token)
    {
        try
        {
            var handle = MetadataTokens.EntityHandle(token);
            if (handle.Kind == HandleKind.FieldDefinition)
                return mr.GetString(mr.GetFieldDefinition((FieldDefinitionHandle)handle).Name);
            if (handle.Kind == HandleKind.MemberReference)
                return mr.GetString(mr.GetMemberReference((MemberReferenceHandle)handle).Name);
        }
        catch { }
        return null;
    }

    private static string? TryResolveMethodName(MetadataReader mr, int token)
    {
        try
        {
            var handle = MetadataTokens.EntityHandle(token);
            if (handle.Kind == HandleKind.MethodDefinition)
                return mr.GetString(mr.GetMethodDefinition((MethodDefinitionHandle)handle).Name);
            if (handle.Kind == HandleKind.MemberReference)
                return mr.GetString(mr.GetMemberReference((MemberReferenceHandle)handle).Name);
        }
        catch { }
        return null;
    }

    private static bool TryResolveColorCtor(MetadataReader mr, int token)
    {
        try
        {
            var handle = MetadataTokens.EntityHandle(token);
            if (handle.Kind == HandleKind.MemberReference)
            {
                var mref = mr.GetMemberReference((MemberReferenceHandle)handle);
                return mr.GetString(mref.Name) == ".ctor" && GetTypeName(mr, mref.Parent) == "Microsoft.Xna.Framework.Color";
            }
        }
        catch { }
        return false;
    }

    private static JsonObject FieldFromJsonValue(string key, JsonNode? value)
    {
        var kind = value switch
        {
            JsonValue jv when jv.TryGetValue<bool>(out _) => "bool",
            JsonValue jv when jv.TryGetValue<long>(out _) => "int",
            JsonValue jv when jv.TryGetValue<double>(out _) => "float",
            JsonValue jv when jv.TryGetValue<string>(out _) => "string",
            JsonArray => "array",
            JsonObject jo when jo.ContainsKey("R") && jo.ContainsKey("G") && jo.ContainsKey("B") && jo.Count <= 4 => "color",
            JsonObject => "object",
            _ => "string",
        };
        return new JsonObject
        {
            ["key"] = key,
            ["label"] = Humanize(key),
            ["tooltip"] = "",
            ["header"] = "",
            ["kind"] = kind,
            ["value"] = value?.DeepClone(),
            ["defaultValue"] = value?.DeepClone(),
            ["reloadRequired"] = false,
        };
    }

    private sealed class MemberAttrs
    {
        public bool JsonIgnore;
        public string? JsonPropertyName;
        public object? DefaultValue;
        public bool HasRange;
        public double Min;
        public double Max;
        public double Increment;
        public bool ExplicitSlider;
        public string? Header;
        public string? LabelKey;
        public string? LabelLiteral;
        public string? TooltipKey;
        public string? TooltipLiteral;
        public bool ReloadRequired;
    }

    private static MemberAttrs MergeAttrs(MemberAttrs primary, MemberAttrs fallback) => new()
    {
        JsonIgnore = primary.JsonIgnore || fallback.JsonIgnore,
        JsonPropertyName = primary.JsonPropertyName ?? fallback.JsonPropertyName,
        DefaultValue = primary.DefaultValue ?? fallback.DefaultValue,
        HasRange = primary.HasRange || fallback.HasRange,
        Min = primary.HasRange ? primary.Min : fallback.Min,
        Max = primary.HasRange ? primary.Max : fallback.Max,
        Increment = primary.Increment > 0 ? primary.Increment : fallback.Increment,
        ExplicitSlider = primary.ExplicitSlider || fallback.ExplicitSlider,
        Header = primary.Header ?? fallback.Header,
        LabelKey = primary.LabelKey ?? fallback.LabelKey,
        LabelLiteral = primary.LabelLiteral ?? fallback.LabelLiteral,
        TooltipKey = primary.TooltipKey ?? fallback.TooltipKey,
        TooltipLiteral = primary.TooltipLiteral ?? fallback.TooltipLiteral,
        ReloadRequired = primary.ReloadRequired || fallback.ReloadRequired,
    };

    private static MemberAttrs ReadMemberAttributes(AssemblyContext ctx, CustomAttributeHandleCollection handles)
    {
        var mr = ctx.Mr;
        var attrs = new MemberAttrs();
        foreach (var ah in handles)
        {
            var ca = mr.GetCustomAttribute(ah);
            var attrType = GetAttributeTypeName(mr, ca.Constructor);
            if (string.IsNullOrEmpty(attrType)) continue;
            var shortName = attrType.Contains('.') ? attrType[(attrType.LastIndexOf('.') + 1)..] : attrType;

            if (shortName is "JsonIgnoreAttribute") { attrs.JsonIgnore = true; continue; }
            if (shortName is "ReloadRequiredAttribute") { attrs.ReloadRequired = true; continue; }
            if (shortName is "SliderAttribute") { attrs.ExplicitSlider = true; continue; }

            try
            {
                var blob = mr.GetBlobReader(ca.Value);
                if (blob.Length < 2 || blob.ReadUInt16() != 1) continue;
                var sigParamTypes = GetCtorParamTypes(mr, ca.Constructor);

                switch (shortName)
                {
                    case "DefaultValueAttribute":
                        if (sigParamTypes.Count == 1)
                            attrs.DefaultValue = ReadFixedArg(ctx, ref blob, sigParamTypes[0]);
                        else if (sigParamTypes.Count == 2 && sigParamTypes[0] == "System.Type" && sigParamTypes[1] == "System.String")
                        {
                            _ = blob.ReadSerializedString(); // type name
                            attrs.DefaultValue = blob.ReadSerializedString(); // string value e.g. "255, 0, 0, 255"
                        }
                        break;
                    case "RangeAttribute":
                        if (sigParamTypes.Count == 2)
                        {
                            var a = ReadFixedArg(ctx, ref blob, sigParamTypes[0]);
                            var b = ReadFixedArg(ctx, ref blob, sigParamTypes[1]);
                            if (TryToDouble(a, out var min) && TryToDouble(b, out var max))
                            {
                                attrs.HasRange = true;
                                attrs.Min = min;
                                attrs.Max = max;
                            }
                        }
                        break;
                    case "IncrementAttribute":
                        if (sigParamTypes.Count == 1 && TryToDouble(ReadFixedArg(ctx, ref blob, sigParamTypes[0]), out var inc))
                            attrs.Increment = inc;
                        break;
                    case "HeaderAttribute":
                        if (sigParamTypes.Count >= 1)
                            attrs.Header = ReadFixedArg(ctx, ref blob, sigParamTypes[0])?.ToString();
                        break;
                    case "LabelKeyAttribute":
                        if (sigParamTypes.Count == 1)
                            attrs.LabelKey = ReadFixedArg(ctx, ref blob, sigParamTypes[0])?.ToString();
                        break;
                    case "LabelAttribute":
                        if (sigParamTypes.Count == 1)
                            attrs.LabelLiteral = ReadFixedArg(ctx, ref blob, sigParamTypes[0])?.ToString();
                        break;
                    case "TooltipKeyAttribute":
                        if (sigParamTypes.Count == 1)
                            attrs.TooltipKey = ReadFixedArg(ctx, ref blob, sigParamTypes[0])?.ToString();
                        break;
                    case "TooltipAttribute":
                        if (sigParamTypes.Count == 1)
                            attrs.TooltipLiteral = ReadFixedArg(ctx, ref blob, sigParamTypes[0])?.ToString();
                        break;
                    case "JsonPropertyAttribute":
                        if (sigParamTypes.Count >= 1 && sigParamTypes[0] == "System.String")
                            attrs.JsonPropertyName = ReadFixedArg(ctx, ref blob, sigParamTypes[0])?.ToString();
                        break;
                }
            }
            catch { /* Ignore complex/custom attribute blobs cleanly */ }
        }
        return attrs;
    }

    private static List<string> GetCtorParamTypes(MetadataReader mr, EntityHandle ctor)
    {
        var provider = new SimpleTypeProvider();
        BlobHandle sigBlob;
        if (ctor.Kind == HandleKind.MemberReference)
            sigBlob = mr.GetMemberReference((MemberReferenceHandle)ctor).Signature;
        else if (ctor.Kind == HandleKind.MethodDefinition)
            sigBlob = mr.GetMethodDefinition((MethodDefinitionHandle)ctor).Signature;
        else return [];
        var blobReader = mr.GetBlobReader(sigBlob);
        var decoder = new SignatureDecoder<string, object?>(provider, mr, null);
        var sig = decoder.DecodeMethodSignature(ref blobReader);
        return [.. sig.ParameterTypes];
    }

    private static object? ReadFixedArg(AssemblyContext ctx, ref BlobReader blob, string type)
    {
        if (ctx.EnumUnderlying.TryGetValue(type, out var underlying))
            return ReadFixedArg(ctx, ref blob, underlying);
        return type switch
        {
            "System.Boolean" => blob.ReadBoolean(),
            "System.Byte" => blob.ReadByte(),
            "System.SByte" => blob.ReadSByte(),
            "System.Int16" => blob.ReadInt16(),
            "System.UInt16" => blob.ReadUInt16(),
            "System.Int32" => blob.ReadInt32(),
            "System.UInt32" => blob.ReadUInt32(),
            "System.Int64" => blob.ReadInt64(),
            "System.UInt64" => blob.ReadUInt64(),
            "System.Single" => blob.ReadSingle(),
            "System.Double" => blob.ReadDouble(),
            "System.String" => blob.ReadSerializedString(),
            "System.Object" => ReadBoxedArg(ctx, ref blob),
            _ => null,
        };
    }

    private static object? ReadBoxedArg(AssemblyContext ctx, ref BlobReader blob)
    {
        var code = (SerializationTypeCode)blob.ReadByte();
        if (code == SerializationTypeCode.Enum)
        {
            var enumTypeName = blob.ReadSerializedString()?.Split(',')[0].Trim() ?? "";
            var underlying = ctx.EnumUnderlying.TryGetValue(enumTypeName, out var u) ? u : "System.Int32";
            return ReadFixedArg(ctx, ref blob, underlying);
        }
        return code switch
        {
            SerializationTypeCode.Boolean => blob.ReadBoolean(),
            SerializationTypeCode.Byte => blob.ReadByte(),
            SerializationTypeCode.SByte => blob.ReadSByte(),
            SerializationTypeCode.Int16 => blob.ReadInt16(),
            SerializationTypeCode.UInt16 => blob.ReadUInt16(),
            SerializationTypeCode.Int32 => blob.ReadInt32(),
            SerializationTypeCode.UInt32 => blob.ReadUInt32(),
            SerializationTypeCode.Int64 => blob.ReadInt64(),
            SerializationTypeCode.UInt64 => blob.ReadUInt64(),
            SerializationTypeCode.Single => blob.ReadSingle(),
            SerializationTypeCode.Double => blob.ReadDouble(),
            SerializationTypeCode.String => blob.ReadSerializedString(),
            _ => null,
        };
    }

    private static bool TryToDouble(object? obj, out double val)
    {
        switch (obj)
        {
            case int i: val = i; return true;
            case long l: val = l; return true;
            case float f: val = f; return true;
            case double d: val = d; return true;
            case byte b: val = b; return true;
            case sbyte sb: val = sb; return true;
            case short s: val = s; return true;
            case ushort us: val = us; return true;
            case uint u: val = u; return true;
            default: val = 0; return false;
        }
    }

    private static bool TryToLong(object? obj, out long val)
    {
        switch (obj)
        {
            case int i: val = i; return true;
            case long l: val = l; return true;
            case byte b: val = b; return true;
            case sbyte sb: val = sb; return true;
            case short s: val = s; return true;
            case ushort us: val = us; return true;
            case uint u: val = u; return true;
            default: val = 0; return false;
        }
    }

    private static string DetectConfigScope(PEReader pe, MetadataReader mr, TypeDefinition td)
    {
        foreach (var mh in td.GetMethods())
        {
            var md = mr.GetMethodDefinition(mh);
            if (mr.GetString(md.Name) != "get_Mode" || md.RelativeVirtualAddress == 0) continue;
            try
            {
                var il = pe.GetMethodBody(md.RelativeVirtualAddress).GetILBytes();
                if (il is { Length: >= 2 })
                {
                    // Skip leading nop (0x00) emitted by Debug builds!
                    for (int i = 0; i < Math.Min(il.Length, 8); i++)
                    {
                        if (il[i] == 0x00) continue;
                        // ldc.i4.0 = 0x16 (ServerSide), ldc.i4.1 = 0x17 (ClientSide)
                        if (il[i] == 0x16) return "ServerSide";
                        if (il[i] == 0x17) return "ClientSide";
                        break;
                    }
                }
            }
            catch { }
        }
        return mr.GetString(td.Name).Contains("Server", StringComparison.OrdinalIgnoreCase) ? "ServerSide" : "ClientSide";
    }

    private static string GetAttributeTypeName(MetadataReader mr, EntityHandle ctor)
    {
        if (ctor.Kind == HandleKind.MemberReference)
            return GetTypeName(mr, mr.GetMemberReference((MemberReferenceHandle)ctor).Parent);
        if (ctor.Kind == HandleKind.MethodDefinition)
            return GetFullTypeName(mr, mr.GetTypeDefinition(mr.GetMethodDefinition((MethodDefinitionHandle)ctor).GetDeclaringType()));
        return "";
    }

    private static string GetTypeName(MetadataReader mr, EntityHandle handle)
    {
        if (handle.IsNil) return "";
        if (handle.Kind == HandleKind.TypeReference)
        {
            var tr = mr.GetTypeReference((TypeReferenceHandle)handle);
            var ns = mr.GetString(tr.Namespace);
            var n = mr.GetString(tr.Name);
            return string.IsNullOrEmpty(ns) ? n : $"{ns}.{n}";
        }
        if (handle.Kind == HandleKind.TypeDefinition)
            return GetFullTypeName(mr, mr.GetTypeDefinition((TypeDefinitionHandle)handle));
        return "";
    }

    private static string GetFullTypeName(MetadataReader mr, TypeDefinition td)
    {
        var ns = mr.GetString(td.Namespace);
        var n = mr.GetString(td.Name);
        return string.IsNullOrEmpty(ns) ? n : $"{ns}.{n}";
    }

    private static long ReadConstantLong(MetadataReader mr, ConstantHandle ch)
    {
        if (ch.IsNil) return 0;
        var c = mr.GetConstant(ch);
        var br = mr.GetBlobReader(c.Value);
        return c.TypeCode switch
        {
            ConstantTypeCode.Byte => br.ReadByte(),
            ConstantTypeCode.SByte => br.ReadSByte(),
            ConstantTypeCode.Int16 => br.ReadInt16(),
            ConstantTypeCode.UInt16 => br.ReadUInt16(),
            ConstantTypeCode.Int32 => br.ReadInt32(),
            ConstantTypeCode.UInt32 => br.ReadUInt32(),
            ConstantTypeCode.Int64 => br.ReadInt64(),
            _ => 0,
        };
    }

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
