using System.Reflection.Metadata;
using System.Reflection.Metadata.Ecma335;
using System.Reflection.PortableExecutable;

namespace MobileLauncher.Stores.ModConfigs;

internal static partial class TmodConfigInspector
{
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
}
