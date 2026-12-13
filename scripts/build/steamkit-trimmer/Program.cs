using Mono.Cecil;
using Mono.Cecil.Cil;

// Safe, whole-type reachability trimmer for SteamKit2.dll.
// Keeps 100% of core SteamKit2 APIs (everything outside SteamKit2.GC.*, SteamKit2.Internal.*,
// and SteamKit2.WebUI.Internal.*) plus the exact transitive closure of protobuf/internal types
// referenced by MobileLauncher.Stores.dll and by kept SteamKit2 types (fields, properties,
// methods, IL instructions, custom attributes, nested types, base types, interfaces, generics).
// Optionally inspects reflection call sites with --audit.

var audit = args.Contains("--audit", StringComparer.Ordinal);
var positional = args.Where(a => !a.StartsWith("--", StringComparison.Ordinal)).ToList();
if (positional.Count < 3)
{
    Console.Error.WriteLine("Usage: SteamKitTrimmer [--audit] <MobileLauncher.Stores.dll> <input-SteamKit2.dll> <output-SteamKit2.dll>");
    return 1;
}

var storesPath = Path.GetFullPath(positional[0]);
var inputPath = Path.GetFullPath(positional[1]);
var outputPath = Path.GetFullPath(positional[2]);

var resolver = new DefaultAssemblyResolver();
resolver.AddSearchDirectory(Path.GetDirectoryName(inputPath)!);
resolver.AddSearchDirectory(Path.GetDirectoryName(storesPath)!);
var readerParams = new ReaderParameters { AssemblyResolver = resolver, ReadWrite = false, InMemory = true };

using var storesModule = ModuleDefinition.ReadModule(storesPath, readerParams);
using var skModule = ModuleDefinition.ReadModule(inputPath, readerParams);

static bool IsPrunableNamespace(string ns) =>
    ns == "SteamKit2.GC" || ns.StartsWith("SteamKit2.GC.", StringComparison.Ordinal) ||
    ns == "SteamKit2.Internal" || ns.StartsWith("SteamKit2.Internal.", StringComparison.Ordinal) ||
    ns == "SteamKit2.WebUI.Internal" || ns.StartsWith("SteamKit2.WebUI.Internal.", StringComparison.Ordinal);

var skAssemblyName = skModule.Assembly.Name.Name;
var skTypesByFullName = new Dictionary<string, TypeDefinition>(StringComparer.Ordinal);
void IndexType(TypeDefinition t)
{
    skTypesByFullName[t.FullName] = t;
    foreach (var n in t.NestedTypes) IndexType(n);
}
foreach (var t in skModule.Types) IndexType(t);

var kept = new HashSet<TypeDefinition>();
var queue = new Queue<TypeDefinition>();

void MarkTypeDef(TypeDefinition? td)
{
    if (td is null || td.Module != skModule) return;
    // Always keep enclosing declaring type chain too
    var cur = td;
    while (cur is not null)
    {
        if (kept.Add(cur))
            queue.Enqueue(cur);
        cur = cur.DeclaringType;
    }
    // Keep all nested types of any kept type (e.g., protobuf nested enums / sub-messages / compiler-generated closures)
    foreach (var nested in td.NestedTypes)
        MarkTypeDef(nested);
}

void MarkTypeRef(TypeReference? tr)
{
    if (tr is null) return;
    switch (tr)
    {
        case TypeDefinition td:
            MarkTypeDef(td);
            return;
        case GenericInstanceType git:
            MarkTypeRef(git.ElementType);
            foreach (var arg in git.GenericArguments) MarkTypeRef(arg);
            return;
        case TypeSpecification spec:
            MarkTypeRef(spec.ElementType);
            return;
        case GenericParameter:
            return;
    }
    if (tr.Scope is AssemblyNameReference anr && anr.Name == skAssemblyName ||
        tr.Scope == skModule)
    {
        if (skTypesByFullName.TryGetValue(tr.FullName, out var found))
            MarkTypeDef(found);
    }
}

void MarkMemberRef(MemberReference? mr)
{
    if (mr is null) return;
    MarkTypeRef(mr.DeclaringType);
    switch (mr)
    {
        case GenericInstanceMethod gim:
            MarkMemberRef(gim.ElementMethod);
            foreach (var arg in gim.GenericArguments) MarkTypeRef(arg);
            break;
        case MethodReference mref:
            MarkTypeRef(mref.ReturnType);
            foreach (var p in mref.Parameters) MarkTypeRef(p.ParameterType);
            break;
        case FieldReference fref:
            MarkTypeRef(fref.FieldType);
            break;
    }
}

void MarkCustomAttributes(ICustomAttributeProvider provider)
{
    if (!provider.HasCustomAttributes) return;
    foreach (var ca in provider.CustomAttributes)
    {
        MarkTypeRef(ca.AttributeType);
        MarkMemberRef(ca.Constructor);
        foreach (var arg in ca.ConstructorArguments) MarkCustomArg(arg);
        foreach (var na in ca.Fields) MarkCustomArg(na.Argument);
        foreach (var na in ca.Properties) MarkCustomArg(na.Argument);
    }
}

void MarkCustomArg(CustomAttributeArgument arg)
{
    MarkTypeRef(arg.Type);
    if (arg.Value is TypeReference tr) MarkTypeRef(tr);
    else if (arg.Value is CustomAttributeArgument nested) MarkCustomArg(nested);
    else if (arg.Value is CustomAttributeArgument[] arr)
    {
        foreach (var item in arr) MarkCustomArg(item);
    }
}

void ScanMethod(MethodDefinition m)
{
    MarkCustomAttributes(m);
    MarkTypeRef(m.ReturnType);
    foreach (var gp in m.GenericParameters)
    {
        MarkCustomAttributes(gp);
        foreach (var c in gp.Constraints) MarkTypeRef(c.ConstraintType);
    }
    foreach (var p in m.Parameters)
    {
        MarkCustomAttributes(p);
        MarkTypeRef(p.ParameterType);
    }
    foreach (var ov in m.Overrides) MarkMemberRef(ov);
    if (!m.HasBody) return;
    foreach (var v in m.Body.Variables) MarkTypeRef(v.VariableType);
    foreach (var eh in m.Body.ExceptionHandlers) MarkTypeRef(eh.CatchType);
    foreach (var instr in m.Body.Instructions)
    {
        switch (instr.Operand)
        {
            case TypeReference tr:
                MarkTypeRef(tr);
                break;
            case MemberReference mr:
                MarkMemberRef(mr);
                break;
            case CallSite cs:
                MarkTypeRef(cs.ReturnType);
                foreach (var p in cs.Parameters) MarkTypeRef(p.ParameterType);
                break;
        }
    }
}

void ScanType(TypeDefinition t)
{
    MarkCustomAttributes(t);
    MarkTypeRef(t.BaseType);
    foreach (var iface in t.Interfaces)
    {
        MarkCustomAttributes(iface);
        MarkTypeRef(iface.InterfaceType);
    }
    foreach (var gp in t.GenericParameters)
    {
        MarkCustomAttributes(gp);
        foreach (var c in gp.Constraints) MarkTypeRef(c.ConstraintType);
    }
    foreach (var f in t.Fields)
    {
        MarkCustomAttributes(f);
        MarkTypeRef(f.FieldType);
    }
    foreach (var p in t.Properties)
    {
        MarkCustomAttributes(p);
        MarkTypeRef(p.PropertyType);
    }
    foreach (var e in t.Events)
    {
        MarkCustomAttributes(e);
        MarkTypeRef(e.EventType);
    }
    foreach (var m in t.Methods) ScanMethod(m);
    foreach (var n in t.NestedTypes) ScanType(n);
}

// 1. Seed from ALL references in MobileLauncher.Stores.dll
foreach (var t in storesModule.Types) ScanType(t);

// 2. Seed ALL non-prunable types in SteamKit2.dll (all core client, auth, CDN, callbacks, discovery, crypto, utils, etc.)
foreach (var t in skModule.Types)
{
    if (!IsPrunableNamespace(t.Namespace))
        MarkTypeDef(t);
}

// 3. Also keep any SteamKit2.Internal.* types directly implementing or used by core SteamKit2 handlers
// (already pulled in automatically by BFS below!), plus audit reflection call sites if requested.
if (audit)
{
    Console.WriteLine("=== Reflection calls in non-prunable SteamKit2 types ===");
    foreach (var t in skModule.Types)
    {
        if (IsPrunableNamespace(t.Namespace)) continue;
        void CheckRefl(TypeDefinition td)
        {
            foreach (var m in td.Methods)
            {
                if (!m.HasBody) continue;
                foreach (var instr in m.Body.Instructions)
                {
                    if (instr.Operand is MethodReference mr &&
                        (mr.Name is "GetTypes" or "GetExportedTypes" or "GetType" or "CreateInstance" or "MakeGenericType" or "GetMethod"))
                    {
                        Console.WriteLine($"  {td.FullName}.{m.Name} -> {mr.DeclaringType.Name}.{mr.Name}");
                    }
                }
            }
            foreach (var n in td.NestedTypes) CheckRefl(n);
        }
        CheckRefl(t);
    }
}

// 4. Transitive BFS over SteamKit2 types
while (queue.Count > 0)
{
    var td = queue.Dequeue();
    MarkCustomAttributes(td);
    MarkTypeRef(td.BaseType);
    foreach (var iface in td.Interfaces)
    {
        MarkCustomAttributes(iface);
        MarkTypeRef(iface.InterfaceType);
    }
    foreach (var gp in td.GenericParameters)
    {
        MarkCustomAttributes(gp);
        foreach (var c in gp.Constraints) MarkTypeRef(c.ConstraintType);
    }
    foreach (var f in td.Fields)
    {
        MarkCustomAttributes(f);
        MarkTypeRef(f.FieldType);
    }
    foreach (var p in td.Properties)
    {
        MarkCustomAttributes(p);
        MarkTypeRef(p.PropertyType);
    }
    foreach (var e in td.Events)
    {
        MarkCustomAttributes(e);
        MarkTypeRef(e.EventType);
    }
    foreach (var m in td.Methods) ScanMethod(m);
    foreach (var n in td.NestedTypes) MarkTypeDef(n);
}

// 5. Remove unreachable top-level types in prunable namespaces
var beforeCount = skModule.Types.Count;
var removedByNs = new Dictionary<string, int>(StringComparer.Ordinal);
for (var i = skModule.Types.Count - 1; i >= 0; i--)
{
    var t = skModule.Types[i];
    if (IsPrunableNamespace(t.Namespace) && !kept.Contains(t))
    {
        removedByNs[t.Namespace] = removedByNs.GetValueOrDefault(t.Namespace) + 1;
        skModule.Types.RemoveAt(i);
    }
}

Directory.CreateDirectory(Path.GetDirectoryName(outputPath)!);
skModule.Write(outputPath);

var beforeSize = new FileInfo(inputPath).Length;
var afterSize = new FileInfo(outputPath).Length;
Console.WriteLine($"SteamKit2 trimmed: {beforeCount} -> {skModule.Types.Count} top-level types; {beforeSize / 1024.0:F1} KiB -> {afterSize / 1024.0:F1} KiB (saves {(beforeSize - afterSize) / 1024.0:F1} KiB)");
if (audit)
{
    foreach (var kv in removedByNs.OrderByDescending(x => x.Value))
        Console.WriteLine($"  removed {kv.Value,5} from {kv.Key}");
}
return 0;
