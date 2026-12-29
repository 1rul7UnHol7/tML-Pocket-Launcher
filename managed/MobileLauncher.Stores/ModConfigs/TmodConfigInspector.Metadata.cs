using System.Reflection;
using System.Reflection.Metadata;
using System.Reflection.PortableExecutable;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace MobileLauncher.Stores.ModConfigs;

internal static partial class TmodConfigInspector
{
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
}
