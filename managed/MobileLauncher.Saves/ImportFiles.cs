using System.IO.Compression;

namespace MobileLauncher.Saves;

public static partial class Library
{
    // The platform copies selected documents to a private temporary directory. Only the
    // worker identifies save families, expands archives and plans the atomic import.
    private static string[] ImportFiles(string stage, string ext, string companion, bool player)
    {
        NoLink(stage);
        var files = new List<string>();
        var suffixes = Suffixes(ext, companion).Concat(player ? Suffixes(".map", ".tmap") : []).ToArray();
        bool Matches(string name) => suffixes.Any(s => name.EndsWith(s, StringComparison.OrdinalIgnoreCase));
        long remaining = 512L << 20;
        int count = 0;
        void CheckLimit(long length)
        {
            if (++count > 10000 || length < 0 || (remaining -= length) < 0)
                throw new InvalidDataException("Too many save files or more than 512 MB in total.");
        }
        void Expand(string archive)
        {
            using var zip = ZipFile.OpenRead(archive);
            string destination = Path.Combine(stage, "." + Guid.NewGuid().ToString("N"));
            foreach (var entry in zip.Entries)
            {
                CheckLimit(0);
                string[] parts = entry.FullName.Replace('\\', '/').Split('/');
                if (parts[^1].Length == 0 || !Matches(parts[^1])) continue;
                if (parts.Length > 16 || !parts.All(SafeName)) throw new InvalidDataException("Invalid filename in archive.");
                CheckLimit(entry.Length);
                string target = Path.Combine(destination, Path.Combine(parts));
                Directory.CreateDirectory(Path.GetDirectoryName(target)!);
                using var input = entry.Open();
                using var output = new FileStream(target, FileMode.CreateNew, FileAccess.Write);
                byte[] buffer = new byte[65536];
                for (int n; (n = input.Read(buffer)) > 0;)
                {
                    if (output.Position + n > entry.Length) throw new InvalidDataException("Invalid archive size.");
                    output.Write(buffer, 0, n);
                }
                if (output.Position != entry.Length) throw new InvalidDataException("Corrupt archive.");
                files.Add(target);
            }
        }

        void Visit(string directory, int depth)
        {
            if (depth > 12) throw new InvalidDataException("Folders are nested too deeply.");
            foreach (string path in Directory.GetFileSystemEntries(directory))
            {
                NoLink(path);
                CheckLimit(0);
                if (Directory.Exists(path)) Visit(path, depth + 1);
                else if (Matches(path))
                {
                    CheckLimit(new FileInfo(path).Length);
                    files.Add(path);
                }
                else if (path.EndsWith(".zip", StringComparison.OrdinalIgnoreCase)) Expand(path);
                else if (depth == 0) throw new IOException("Select saves of one type and their companion files.");
            }
        }
        Visit(stage, 0);
        return files.ToArray();
    }
}
