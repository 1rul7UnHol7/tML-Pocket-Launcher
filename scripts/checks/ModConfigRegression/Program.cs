using System.Text.Json.Nodes;
using MobileLauncher.Stores.ModConfigs;

var root = Directory.CreateTempSubdirectory("mod-config-");
var archive = Path.Combine(root.FullName, "Example.tmod");
var file = Path.Combine(root.FullName, "Example_Options.json");
var extra = Path.Combine(root.FullName, "Example_Extra.json");

JsonObject Inspect(string path)
{
    var configs = TmodConfigInspector.InspectMod(archive, root.FullName, "en")["configs"]!.AsArray();
    return configs.Single(c => (string?)c!["fileName"] == Path.GetFileName(path))!.AsObject();
}

static void Check(bool ok, string message)
{
    if (!ok) throw new InvalidOperationException(message);
}

static void CheckNull(JsonObject obj, string key)
{
    Check(obj.TryGetPropertyValue(key, out var value) && value is null, $"Expected explicit null for {key} in {obj}");
}

try
{
    // The inspector reads metadata only. Package this test assembly as a one-entry mod.
    var bytes = File.ReadAllBytes(typeof(Fixture.Options).Assembly.Location);
    using (var writer = new BinaryWriter(File.Create(archive)))
    {
        writer.Write("TMOD"u8);
        writer.Write("1.0");
        writer.Write(new byte[20 + 256]);
        writer.Write(bytes.Length);
        writer.Write("Example");
        writer.Write("1.0");
        writer.Write(1);
        writer.Write("Example.dll");
        writer.Write(bytes.Length);
        writer.Write(bytes.Length);
        writer.Write(bytes);
    }

    var initial = JsonNode.Parse((string)Inspect(file)["rawJson"]!)!.AsObject();
    Check(initial["Label"] is not null && initial["Section"] is JsonObject, "Missing keys need defaults");

    File.WriteAllText(file, """
        { "Label":null, "Section":null, "Counts":null, "Other":{"Name":null, "Extra":null}, "Unknown":null }
        """);
    var schema = Inspect(file);
    var draft = JsonNode.Parse((string)schema["rawJson"]!)!.AsObject();
    draft["Enabled"] = true;
    File.WriteAllText(file, draft.ToJsonString());
    var reopened = JsonNode.Parse((string)Inspect(file)["rawJson"]!)!.AsObject();
    Check((bool)reopened["Enabled"]!, "Edit lost");
    foreach (var key in new[] { "Label", "Section", "Counts", "Unknown" }) CheckNull(reopened, key);
    CheckNull(reopened["Other"]!.AsObject(), "Name");
    CheckNull(reopened["Other"]!.AsObject(), "Extra");
    Check(reopened["Other"]!["Level"] is not null, "Missing nested key needs a default");
    foreach (var key in new[] { "Label", "Section", "Counts" })
    {
        var field = schema["fields"]!.AsArray().Single(f => (string?)f!["key"] == key)!.AsObject();
        CheckNull(field, "value");
        Check(field["defaultValue"] is not null, $"Reset value lost for {key}");
    }

    foreach (var text in new[] { "{ unfinished\n", "[1,2]", "null", "{\"key\":1,\"key\":2}" })
    {
        File.WriteAllText(file, text);
        File.WriteAllText(extra, text);
        foreach (var path in new[] { file, extra })
        {
            var tab = Inspect(path);
            Check((string?)tab["rawJson"] == text && (bool?)tab["rawOnly"] == true, $"Lost raw text for {path}");
        }
    }
    Console.WriteLine("PASS: missing defaults, null round trip, nested fields, schema values and raw fallback");
}
finally
{
    File.Delete(file);
    File.Delete(extra);
    File.Delete(archive);
    root.Delete();
}

namespace Fixture
{
    public abstract class ModConfig { }

    public class Options : ModConfig
    {
        public bool Enabled;
        public string? Label = "default";
        public Group? Section = new();
        public Group? Other = new();
        public int[]? Counts;
    }

    public class Group
    {
        public string? Name = "name";
        public int Level = 3;
    }
}
