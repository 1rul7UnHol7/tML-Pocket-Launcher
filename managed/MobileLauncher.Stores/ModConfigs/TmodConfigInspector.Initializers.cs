using System.Buffers.Binary;
using System.Reflection.Metadata;
using System.Reflection.Metadata.Ecma335;
using System.Reflection.PortableExecutable;

namespace MobileLauncher.Stores.ModConfigs;

internal static partial class TmodConfigInspector
{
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
}
