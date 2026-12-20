using System.Collections.Concurrent;
using System.Reflection;
using System.Reflection.Metadata;
using System.Reflection.PortableExecutable;
using System.Runtime.Loader;

namespace MobileLauncher.Bootstrap.Runtime;

/// <summary>Search one release without registering process-wide assembly handlers.</summary>
internal sealed class GameAssemblyLookup
{
    private readonly string _assemblyDirectory;
    private readonly string? _compatibilityDirectory;
    private readonly Lazy<IReadOnlyDictionary<string, string[]>> _assemblyIndex;
    private readonly ConcurrentDictionary<string, bool> _referenceAssemblyCache = new(StringComparer.OrdinalIgnoreCase);

    internal GameAssemblyLookup(string assemblyDirectory, string? compatibilityDirectory = null, bool skipRefDirectories = false)
    {
        _assemblyDirectory = Path.GetFullPath(assemblyDirectory);
        _compatibilityDirectory = compatibilityDirectory;
        _assemblyIndex = new Lazy<IReadOnlyDictionary<string, string[]>>(
            () => BuildAssemblyIndex(Path.Combine(_assemblyDirectory, "Libraries"), skipRefDirectories),
            LazyThreadSafetyMode.ExecutionAndPublication);
    }

    private IEnumerable<string> Candidates(string fileName)
    {
        if (!string.IsNullOrWhiteSpace(_compatibilityDirectory))
        {
            var compatibility = Path.Combine(_compatibilityDirectory, fileName);
            if (File.Exists(compatibility)) yield return compatibility;
        }

        var local = Path.Combine(_assemblyDirectory, fileName);
        if (File.Exists(local)) yield return local;

        // Don't walk Libraries when a higher-priority exact match already satisfied the request.
        if (_assemblyIndex.Value.TryGetValue(fileName, out var indexed))
        {
            foreach (var path in indexed) yield return path;
        }
    }

    internal string? FindAssemblyPath(AssemblyName requestedAssembly)
    {
        var name = requestedAssembly.Name;
        if (string.IsNullOrEmpty(name) || name.AsSpan().IndexOfAny('/', '\\', ':') >= 0) return null;

        var version = requestedAssembly.Version;
        var token = requestedAssembly.GetPublicKeyToken();
        string? fallback = null;
        foreach (var path in Candidates(name + ".dll"))
        {
            if (IsReferenceAssembly(path)) continue;
            var candidate = ReadAssemblyName(path);
            if (candidate is null || !string.Equals(candidate.Name, name, StringComparison.OrdinalIgnoreCase)) continue;
            if (token is { Length: > 0 } && !token.AsSpan().SequenceEqual(candidate.GetPublicKeyToken())) continue;
            if (version is null or { Major: 0, Minor: 0, Build: 0, Revision: 0 } || candidate.Version == version)
            {
                return path;
            }

            // Only relax the version after all locations have had a chance at an exact match.
            fallback ??= path;
        }
        return fallback;
    }

    internal Assembly? Load(AssemblyLoadContext context, AssemblyName requestedAssembly, bool logResolution = false)
    {
        for (int attempt = 0; attempt < 4; attempt++)
        {
            var path = FindAssemblyPath(requestedAssembly);
            if (path is null)
            {
                return null;
            }

            try
            {
                if (logResolution)
                {
                    Console.WriteLine($"[MobileLauncher.Bootstrap] Resolved {requestedAssembly.FullName} from {path}");
                }
                return context.LoadFromAssemblyPath(path);
            }
            catch (BadImageFormatException)
            {
                // Mark non-standard metadata-only/reference DLLs and retry remaining candidates.
                _referenceAssemblyCache[path] = true;
            }
        }

        return null;
    }

    private static IReadOnlyDictionary<string, string[]> BuildAssemblyIndex(string libraryDirectory, bool skipRefDirectories)
    {
        if (!Directory.Exists(libraryDirectory))
        {
            return new Dictionary<string, string[]>(StringComparer.OrdinalIgnoreCase);
        }

        return Directory.EnumerateFiles(libraryDirectory, "*.dll", SearchOption.AllDirectories)
            .Where(path => !skipRefDirectories || !path.Contains("/ref/") && !path.Contains("\\ref\\"))
            .Select(path => (Name: Path.GetFileName(path)!, Path: path))
            .GroupBy(file => file.Name, StringComparer.OrdinalIgnoreCase)
            .ToDictionary(
                group => group.Key,
                group => group
                    .Select(file => file.Path)
                    .OrderBy(GetAssemblyCandidatePriority)
                    .ToArray(),
                StringComparer.OrdinalIgnoreCase);
    }

    private static int GetAssemblyCandidatePriority(string path)
    {
        if (IsAndroidRuntime() &&
            path.Contains(
                $"{Path.DirectorySeparatorChar}runtimes{Path.DirectorySeparatorChar}linux{Path.DirectorySeparatorChar}",
                StringComparison.OrdinalIgnoreCase))
        {
            return 0;
        }

        if (path.Contains(
                $"{Path.DirectorySeparatorChar}runtimes{Path.DirectorySeparatorChar}",
                StringComparison.OrdinalIgnoreCase))
        {
            return 1;
        }

        return 2;
    }

    private static bool IsAndroidRuntime()
    {
        return OperatingSystem.IsAndroid() ||
            !string.IsNullOrWhiteSpace(Environment.GetEnvironmentVariable("ANDROID_ROOT"));
    }

    private bool IsReferenceAssembly(string path) =>
        _referenceAssemblyCache.GetOrAdd(path, static p => ProbeIsReferenceAssembly(p));

    private static bool ProbeIsReferenceAssembly(string path)
    {
        try
        {
            using var stream = File.OpenRead(path);
            using var peReader = new PEReader(stream);
            if (!peReader.HasMetadata)
            {
                return false;
            }

            var reader = peReader.GetMetadataReader();
            if (!reader.IsAssembly)
            {
                return false;
            }

            foreach (var handle in reader.GetAssemblyDefinition().GetCustomAttributes())
            {
                var attribute = reader.GetCustomAttribute(handle);
                StringHandle attrTypeName = default;
                StringHandle attrNamespace = default;
                if (attribute.Constructor.Kind == HandleKind.MemberReference)
                {
                    var memberRef = reader.GetMemberReference((MemberReferenceHandle)attribute.Constructor);
                    if (memberRef.Parent.Kind == HandleKind.TypeReference)
                    {
                        var typeRef = reader.GetTypeReference((TypeReferenceHandle)memberRef.Parent);
                        attrTypeName = typeRef.Name;
                        attrNamespace = typeRef.Namespace;
                    }
                }
                else if (attribute.Constructor.Kind == HandleKind.MethodDefinition)
                {
                    var methodDef = reader.GetMethodDefinition((MethodDefinitionHandle)attribute.Constructor);
                    var typeDef = reader.GetTypeDefinition(methodDef.GetDeclaringType());
                    attrTypeName = typeDef.Name;
                    attrNamespace = typeDef.Namespace;
                }

                if (!attrTypeName.IsNil &&
                    reader.StringComparer.Equals(attrTypeName, "ReferenceAssemblyAttribute") &&
                    reader.StringComparer.Equals(attrNamespace, "System.Runtime.CompilerServices"))
                {
                    return true;
                }
            }

            return false;
        }
        catch (Exception exception) when (exception is IOException or BadImageFormatException or UnauthorizedAccessException)
        {
            return false;
        }
    }

    private static AssemblyName? ReadAssemblyName(string path)
    {
        try
        {
            return AssemblyName.GetAssemblyName(path);
        }
        catch (Exception exception) when (exception is IOException or BadImageFormatException or UnauthorizedAccessException)
        {
            return null;
        }
    }
}
