using System.Text.Json.Nodes;

namespace MobileLauncher.Stores.ModConfigs;

internal static partial class TmodConfigInspector
{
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
}
