using SaveCoreTests;
using MobileLauncher.SaveCore;
using System.Text.Json.Nodes;

var temp = Directory.CreateTempSubdirectory("pocket-checks-");
try {
    foreach (var (name, check) in new (string, Action<string>)[] { ("Player",PlayerChecks.Run), ("World",WorldChecks.Run), ("Mod",ModChecks.Run) }) {
        check(temp.CreateSubdirectory(name).FullName);
        Console.WriteLine($"PASS {name}");
    }
    var service = new PreviewService(temp.FullName, temp.CreateSubdirectory("cache").FullName);
    temp.CreateSubdirectory("userdata");
    var request = new JsonObject { ["schemaVersion"] = 1, ["instanceId"] = "default", ["keys"] = new JsonArray(), ["language"] = "zh" };
    var id = Guid.NewGuid().ToString();
    var response = await service.RunAsync("preview.v1.resources", request, id);
    if (response["requestId"]!.GetValue<string>() != id || service.Cancel(id)) throw new Exception("Request id mismatch");
    request["entryId"] = "../other.plr";
    try { await service.RunAsync("preview.v1.player", request,id); throw new Exception("Unexpected path"); } catch (InvalidDataException) { }
    Console.WriteLine("PASS PreviewService");
} finally {
    if (temp.Parent?.FullName == Path.TrimEndingDirectorySeparator(Path.GetTempPath()) && temp.Name.StartsWith("pocket-checks-")) temp.Delete(true);
}
