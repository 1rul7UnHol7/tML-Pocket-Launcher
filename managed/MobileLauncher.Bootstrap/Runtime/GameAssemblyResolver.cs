using System.Reflection;
using System.Runtime.Loader;

namespace MobileLauncher.Bootstrap.Runtime;

/// <summary>Resolves game dependencies while keeping launcher detours isolated from release copies.</summary>
public sealed class GameAssemblyResolver : IDisposable
{
    public static string BundledCompatibilityDirectory => Path.Combine(AppContext.BaseDirectory,
        Environment.Version.Major == 11 && Environment.Is64BitProcess ? "MonoMod.Android11" : "MonoMod.Android");

    private readonly GameAssemblyLookup _lookup;

    public GameAssemblyResolver(string assemblyDirectory, string? compatibilityDirectory = null)
    {
        _lookup = new GameAssemblyLookup(assemblyDirectory, compatibilityDirectory);
        AssemblyLoadContext.Default.Resolving += OnResolving;
        AppDomain.CurrentDomain.AssemblyResolve += OnAssemblyResolve;
    }

    private Assembly? OnResolving(AssemblyLoadContext context, AssemblyName requestedAssembly) =>
        _lookup.Load(context, requestedAssembly, logResolution: true);

    private Assembly? OnAssemblyResolve(object? sender, ResolveEventArgs args) =>
        OnResolving(AssemblyLoadContext.Default, new AssemblyName(args.Name));

    public void Dispose()
    {
        AssemblyLoadContext.Default.Resolving -= OnResolving;
        AppDomain.CurrentDomain.AssemblyResolve -= OnAssemblyResolve;
    }
}
