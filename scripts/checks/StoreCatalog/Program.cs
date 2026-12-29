using System.Text.Json.Nodes;
using MobileLauncher.Stores.Gog;
using MobileLauncher.Stores.ModConfigs;
using MobileLauncher.Stores.Workshop;

var query = new WorkshopQuery(1281930, "popular", 2, 20, "  Example  ", Version: "1.4.4");
var request = WorkshopService.BuildQueryRequest(query);
Require(request.appid == 1281930 && request.page == 2 && request.numperpage == 20, "Workshop paging");
Require(request.search_text == "Example" && request.query_type == 12 && request.days == 0, "Search ranking");
Require(request.requiredtags.Contains("1.4.4"), "Loader tag");
Reject<ArgumentOutOfRangeException>(() => WorkshopService.BuildQueryRequest(query with { AppId = 42 }));
Reject<ArgumentException>(() => WorkshopService.BuildQueryRequest(query with { AppId = 105600 }));
Require(WorkshopService.WorkshopArchivePath(@"packs\item.tmod") == "packs/item.tmod", "Archive separator");
Reject<InvalidDataException>(() => WorkshopService.WorkshopArchivePath("../item.tmod"));
Require(typeof(GogSession).Assembly.GetManifestResourceNames().Contains("MobileLauncher.Stores.GogClient.json"),
    "GOG resource identity");

var temp = Directory.CreateTempSubdirectory("store-catalog-");
try
{
    string path = Path.Combine(temp.FullName, "Example.tmod");
    File.WriteAllText(path, "bad!");
    Reject<InvalidDataException>(() => TmodConfigInspector.InspectMod(path, temp.FullName, "en"));
    using (var writer = new BinaryWriter(File.Create(path)))
    {
        writer.Write("TMOD"u8);
        writer.Write("2025.1");
        writer.Write(new byte[20 + 256]);
        writer.Write(1);
        writer.Write("Example");
        writer.Write("1.0");
        writer.Write(1);
        writer.Write("icon.png");
        writer.Write(1);
        writer.Write(1);
        writer.Write((byte)0);
    }
    File.WriteAllText(Path.Combine(temp.FullName, "Example_Client.json"), """{"ShowHud":true}""");
    File.WriteAllText(Path.Combine(temp.FullName, "Other_Client.json"), "{}");
    JsonObject result = TmodConfigInspector.InspectMod(path, temp.FullName, "zh-CN");
    JsonNode config = result["configs"]!.AsArray().Single()!;
    Require(config["className"]!.GetValue<string>() == "Client", "Config ownership");
    JsonNode field = config["fields"]!.AsArray().Single()!;
    Require(field["key"]!.GetValue<string>() == "ShowHud" && field["value"]!.GetValue<bool>(), "Saved field");
}
finally
{
    temp.Delete(true);
}

static void Require(bool condition, string scenario)
{
    if (!condition)
    {
        throw new InvalidOperationException(scenario);
    }
    Console.WriteLine($"PASS {scenario}");
}

static void Reject<T>(Action action) where T : Exception
{
    try
    {
        action();
    }
    catch (T)
    {
        Console.WriteLine($"PASS rejected {typeof(T).Name}");
        return;
    }
    throw new InvalidOperationException($"Expected {typeof(T).Name}");
}
