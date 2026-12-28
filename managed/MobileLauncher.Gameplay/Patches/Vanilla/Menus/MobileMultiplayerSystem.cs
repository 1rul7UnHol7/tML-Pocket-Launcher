using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Sockets;
using System.Threading;
using System.Threading.Tasks;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input;
using Newtonsoft.Json;
using Newtonsoft.Json.Linq;
using Terraria;
using Terraria.Audio;
using Terraria.GameContent.UI.States;
using Terraria.GameInput;
using Terraria.ID;
using Terraria.ModLoader;
using Terraria.Social;
using Terraria.Net;

namespace MobileJoystick;

internal sealed partial class MobileMultiplayerSystem : MobileSystem
{
	private const int MobileMenuMode = 12012;
	private enum Page { Browser, AddServer, Trust, HostOptions, HostMethod }
	private bool integratedHost, integratedAvailable;
	private static bool session, choosingPlayer;
	private Page page;
	private bool localExpanded = true, remoteExpanded = true, skipTrustPrompt, inviteOnly;
	private readonly LocalServerBrowser localServers = new();
	private readonly SteamFriendLobbies steamRooms = new();
	private bool steamExpanded = true;
	private static bool SteamOnline => SocialAPI.Network is Terraria.Social.Steam.NetClientSocialModule;
	private CancellationTokenSource lookup;
	private int maximumPlayers = 8;
	private string hostPort = "7777";
	private string address = "", port = "7777", password = "", hostPassword = "", notice = "";
	private bool down, previousDown, waitForRelease = true, escapeDown;
	private int touchId = -1, pressAction = -1, wheel;
	private Vector2 pointer, pressPosition, lastPointer;
	private bool dragging;
	private float scroll;
	private MobileMultiplayerLayout layout;
	private Action<string> saveEdit;
	private string editText = "";
	private int editingField = -1;
	private long caretStart;
	private MobileMultiplayerLayout CurrentLayout() => new(PlayerInput.RealScreenWidth, PlayerInput.RealScreenHeight,
		editingField, editingField >= 0 && AppContext.GetData("MobileLauncher.ImeCoveredFraction") is float coverage ? coverage : 0,
		page == Page.HostOptions);
	private bool secretEdit;
	private readonly List<SavedEndpoint> endpoints = new();
	private static MobileMultiplayerSystem Instance => MobileControlsSession.Get<MobileMultiplayerSystem>();
	internal static bool Active => !Main.dedServ && Main.gameMenu && Main.menuMode == MobileMenuMode && Enabled;
	internal static bool HostWorldSelection => session && Main.menuMultiplayer && Main.menuServer;
	private static bool Enabled => UiTextureAssets.Available
		&& MobileJoystickConfig.Instance?.EnableMobileControls == true && !MobileJoystickInput.UseNativeInterface;
	private static string T(string key) => MobileSettingsCatalog.Text(key);
	private string EndpointPath => Path.Combine(Main.SavePath, "ModConfigs", "MobileJoystick_Servers.json");

	public override void Load()
	{
		if (Main.dedServ) return;
		On_Main.DrawMenu += DrawMenu;
	}
	public override void Unload()
	{
		if (Main.dedServ) return;
		FinishEdit(false);
		localServers.Dispose();
		CancelLookup();
		listClip?.Dispose();
		On_Main.DrawMenu -= DrawMenu;
		session = choosingPlayer = false;
	}
	internal static void Open()
	{
		session = choosingPlayer = true;
		Main.LoadPlayers(); Main.menuMultiplayer = true; Main.menuServer = false;
		Main.ClearPendingPlayerSelectCallbacks(); Main.menuMode = 1;
		Instance.CancelPress(); Instance.LoadEndpoints();
	}
	internal static void ShowBrowser()
	{
		if (choosingPlayer) (AppContext.GetData("MobileLauncher.RequestLocalNetwork") as Action)?.Invoke();
		session = true; choosingPlayer = false;
		Main.menuMultiplayer = true; Main.menuServer = false;
		Instance.page = Page.Browser; Instance.notice = "";
		Main.menuMode = MobileMenuMode; Instance.CancelPress();
	}
	private void ShowHostWorlds()
	{
		Main.menuMultiplayer = Main.menuServer = true; Main.menuMode = 6; CancelPress();
	}
	public override void OnWorldUnload() { FinishEdit(false); session = choosingPlayer = false; CancelPress(); }
	private void CancelPress()
	{
		down = previousDown = dragging = false; touchId = pressAction = -1; waitForRelease = true;
	}
	public override void PostUpdateInput()
	{
		if (!Active || page != Page.Browser) {
			localServers.Dispose();
			CancelLookup();
		}
		if (!Enabled) {
			FinishEdit(false);
			if (Main.menuMode == MobileMenuMode) Main.menuMode = page is Page.HostOptions or Page.HostMethod ? 889 : 12;
			session = choosingPlayer = false; CancelPress(); return;
		}
		if (!Main.gameMenu || Main.menuMode == 0) { FinishEdit(false); session = choosingPlayer = false; CancelPress(); return; }
		if (choosingPlayer && Main.menuMode == 13) ShowBrowser();
		if (Main.menuMode == 12) { if (session) ShowBrowser(); else Open(); }
		if (session && Main.menuServer && Main.menuMode is 889 or 30) {
			page = Page.HostOptions; hostPassword = Netplay.ServerPassword ?? "";
			inviteOnly = !Main.MenuServerMode.HasFlag(ServerMode.FriendsCanJoin);
			Main.menuMode = MobileMenuMode; CancelPress();
		}
		if (!Active) { FinishEdit(false); CancelPress(); return; }
		layout = CurrentLayout();
		if (!Main.hasFocus || MobileTitleEditor.Active) { CancelPress(); return; }
		if (page == Page.Browser && !previousDown) {
			if (SteamOnline && steamExpanded) steamRooms.Update();
			localServers.Update();
			ClampScroll(scroll);
		}
		bool escape = Keyboard.GetState().IsKeyDown(Keys.Escape);
		if (escape && !escapeDown) { escapeDown = true; Back(); return; }
		escapeDown = escape; ReadPointer();
	}
	private void ReadPointer()
	{
		down = MobileTouchInput.ReadUiPointer(ref touchId, ref pointer, out bool cancelled);
		var mouse = Mouse.GetState();
		int delta = mouse.ScrollWheelValue - wheel; wheel = mouse.ScrollWheelValue;
		if (waitForRelease) { if (!down) waitForRelease = false; return; }
		if (cancelled) { CancelPress(); return; }
		if (page == Page.Browser && delta != 0 && layout.List.Contains(pointer.ToPoint())) ClampScroll(scroll - delta / 120f * 44);
		if (down && !previousDown) { pressPosition = lastPointer = pointer; pressAction = Hit(pointer); dragging = false; }
		if (down && pressAction == 30) SetPlayerCount(pointer.X);
		if (down && page == Page.Browser && layout.List.Contains(pressPosition.ToPoint())) {
			if (Vector2.DistanceSquared(pointer, pressPosition) > 64 * layout.Scale * layout.Scale) dragging = true;
			if (dragging) ClampScroll(scroll + (lastPointer.Y - pointer.Y) / layout.Scale);
		}
		lastPointer = pointer;
		if (!down && previousDown && !dragging && pressAction >= 0 && Hit(pointer) == pressAction) Execute(pressAction);
		previousDown = down;
	}
	private const int HeaderHeight = 50, RoomHeight = 90, SavedHeight = 56;
	private int SteamHeight => !SteamOnline ? 0 : HeaderHeight + (steamExpanded ? Math.Max(1, steamRooms.Rooms.Count) * SavedHeight : 0);
	private Rectangle SteamCard(int index) => layout.ListRow(HeaderHeight + index * SavedHeight - scroll, SavedHeight - 4);
	private int RemoteTop => SteamHeight + HeaderHeight + (localExpanded ? Math.Max(1, localServers.Rooms.Count) * RoomHeight : 0);
	private void ClampScroll(float value)
	{
		int height = RemoteTop + (endpoints.Count == 0 ? 0 : HeaderHeight + (remoteExpanded ? endpoints.Count * SavedHeight : 0));
		scroll = Math.Clamp(value, 0, Math.Max(0, height - layout.List.Height / layout.Scale));
	}
	private Rectangle LocalHeader => layout.ListRow(SteamHeight - scroll, HeaderHeight);
	private Rectangle LocalCard(int index) => layout.ListRow(SteamHeight + HeaderHeight + index * RoomHeight - scroll, RoomHeight - 5);
	private Rectangle RemoteHeader => layout.ListRow(RemoteTop - scroll, HeaderHeight);
	private Rectangle RemoteCard(int index) => layout.ListRow(RemoteTop + HeaderHeight + index * SavedHeight - scroll, SavedHeight - 4);
	private void SetPlayerCount(float x) => maximumPlayers = Math.Clamp(1 + (int)Math.Round(7 * (x - layout.Slider.Left) / layout.Slider.Width), 1, 8);
	private int Hit(Vector2 point)
	{
		Point p = point.ToPoint();
		if (page == Page.Browser) {
			if (layout.Back.Contains(p)) return 0;
			if (layout.Add.Contains(p)) return 1;
			if (layout.HostTab.Contains(p)) return 3;
			if (!layout.List.Contains(p)) return -1;
			if (SteamOnline) {
				if (layout.ListRow(-scroll, HeaderHeight).Contains(p)) return 6;
				if (steamExpanded) for (int i = 0; i < steamRooms.Rooms.Count; i++)
					if (SteamCard(i).Contains(p)) return 10000 + i;
			}
			if (LocalHeader.Contains(p)) return 4;
			if (localExpanded) for (int i = 0; i < localServers.Rooms.Count; i++) if (LocalCard(i).Contains(p)) return 200 + i;
			if (endpoints.Count > 0 && RemoteHeader.Contains(p)) return 5;
			if (remoteExpanded) for (int i = 0; i < endpoints.Count; i++) if (RemoteCard(i).Contains(p)) return 100 + i;
		} else if (page == Page.AddServer) {
			if (layout.FormBack.Contains(p)) return 0;
			if (layout.FormAdd.Contains(p) && HasAddress) return 20;
			for (int i = 0; i < 3; i++) if (layout.Field(i).Contains(p)) return 10 + i;
		} else if (page == Page.Trust) {
			for (int i = 0; i < 3; i++) if (layout.TrustButton(i).Contains(p)) return 40 + i;
		} else if (page == Page.HostMethod) {
			if (layout.HostBack.Contains(p)) return 0;
			if (layout.HostStart.Contains(p)) return 52;
			if (layout.MethodCard(false).Contains(p)) return 50;
			if (layout.MethodCard(true).Contains(p)) return 51;
		} else {
			if (layout.HostBack.Contains(p)) return 0;
			if (layout.HostStart.Contains(p)) return 21;
			for (int i = 0; i < 4; i++) if (layout.HostOption(i).Contains(p)) return 30 + i;
		}
		return -1;
	}
	private void Execute(int action)
	{
		// Switching rows keeps the same IME session, avoiding a hide/show race.
		if (action is not (10 or 11 or 12 or 32 or 33)) FinishEdit(true);
		SoundEngine.PlaySound(SoundID.MenuTick);
		switch (action) {
			case 0: Back(); break;
			case 1:
				CancelLookup(); page = Page.AddServer; notice = ""; address = password = ""; port = "7777"; break;
			case 3: ShowHostWorlds(); break;
			case 4: localExpanded = !localExpanded; scroll = 0; break;
			case 6: steamExpanded = !steamExpanded; ClampScroll(scroll); break;
			case 5: remoteExpanded = !remoteExpanded; scroll = 0; break;
			case 10: Edit(0, address, v => address = v.Trim()); break;
			case 11: Edit(1, port, v => port = v.Trim()); break;
			case 12: Edit(2, password, v => password = v, true); break;
			case 20:
				if (!ValidateEndpoint()) break;
				if (skipTrustPrompt) SaveEndpoint(false);
				else page = Page.Trust;
				break;
			case 40: Back(); break;
			case 41: SaveEndpoint(true); break;
			case 42: SaveEndpoint(false); break;
			case 21:
				if (!ushort.TryParse(hostPort, out ushort number) || number == 0) { notice = T("PortMustBeBetween1And65535"); break; }
				integratedAvailable = AppContext.GetData("tMLPocket.CanStartIntegratedHost") is Func<bool> available && available();
				integratedHost = integratedAvailable && (Environment.GetEnvironmentVariable("TML_MOBILE_PATCHES") ?? "").Split(',').Contains("mobile-hosting");
				page = Page.HostMethod; notice = ""; break;
			case 50: integratedHost = false; notice = ""; break;
			case 51:
				if (integratedAvailable) { integratedHost = true; notice = ""; }
				else notice = T("TheHostLauncherIsUnavailableInThisVersion");
				break;
			case 52: StartHost(); break;
			case 31:
				if (SocialAPI.Network != null) {
					if (layout.Toggle(layout.HostOption(1), true).Contains(pointer.ToPoint())) inviteOnly = true;
					else if (layout.Toggle(layout.HostOption(1), false).Contains(pointer.ToPoint())) inviteOnly = false;
				}
				else notice = T("InviteOnlyRequiresSteamNetworking");
				break;
			case 32: Edit(2, hostPort, v => hostPort = v.Trim()); break;
			case 33: Edit(3, hostPassword, v => hostPassword = v, true); break;
			default:
				if (action >= 10000 && action - 10000 < steamRooms.Rooms.Count &&
					SocialAPI.Network is Terraria.Social.Steam.NetClientSocialModule steam) {
					CancelLookup();
					session = choosingPlayer = false;
					steam.ConnectToLobby(steamRooms.Rooms[action - 10000].Lobby);
				} else if (action >= 200 && action - 200 < localServers.Rooms.Count) {
					var endpoint = localServers.Rooms[action - 200].Endpoint;
					Join(endpoint.Address.ToString(), endpoint.Port, "");
				} else if (action >= 100 && action - 100 < endpoints.Count) {
					SavedEndpoint endpoint = endpoints[action - 100];
					Join(endpoint.Address, endpoint.Port, endpoint.Password);
				}
				break;
		}
		CancelPress();
	}
	private void Back()
	{
		if (saveEdit != null) { FinishEdit(false); CancelPress(); return; }
		if (page == Page.HostMethod) { page = Page.HostOptions; notice = ""; }
		else if (page == Page.HostOptions) ShowHostWorlds();
		else if (page == Page.Trust) page = Page.AddServer;
		else if (page == Page.AddServer) { password = ""; ShowBrowser(); }
		else if (lookup != null) { CancelLookup(); notice = ""; }
		else { choosingPlayer = true; Main.menuServer = false; Main.menuMode = 1; Main.LoadPlayers(); }
		CancelPress(); SoundEngine.PlaySound(SoundID.MenuClose);
	}
	private void Edit(int field, string initial, Action<string> save, bool secret = false)
	{
		if (saveEdit != null) {
			saveEdit(editText);
			if (field == editingField) initial = editText;
		}
		Main.clrInput();
		editingField = field; editText = initial; saveEdit = save; secretEdit = secret;
		caretStart = Environment.TickCount64;
		layout = CurrentLayout();
		MobileTextInputSystem.Focus(this, page == Page.AddServer ? layout.Field(field) : layout.HostOption(field), fieldClick: true);
		PlayerInput.WritingText = true;
	}
	private void FinishEdit(bool save)
	{
		if (saveEdit == null) return;
		if (save) { saveEdit(editText); notice = ""; }
		saveEdit = null; editingField = -1; editText = "";
		MobileTextInputSystem.Blur(this);
		PlayerInput.WritingText = false;
	}
	private void UpdateTextInput()
	{
		if (saveEdit == null || !Main.hasFocus) return;
		PlayerInput.WritingText = true;
		Main.instance.HandleIME();
		string input = Main.GetInputText(editText);
		if (editText != input) caretStart = Environment.TickCount64;
		editText = input;
		if (editText.Length > 255) editText = editText[..255];
		if (Main.inputTextEnter) FinishEdit(true);
		else if (Main.inputTextEscape) FinishEdit(false);
	}
	private bool HasAddress => !string.IsNullOrWhiteSpace(editingField == 0 ? editText : address);
	private bool ValidateEndpoint()
	{
		if (Uri.CheckHostName(address) is not (UriHostNameType.IPv4 or UriHostNameType.Dns)) { notice = T("EnterAValidIPAddressOrHostName"); return false; }
		if (!ushort.TryParse(port, out ushort number) || number == 0) { notice = T("PortMustBeBetween1And65535"); return false; }
		return true;
	}
	private void SaveEndpoint(bool always)
	{
		int number = int.Parse(port);
		var updated = endpoints.Where(e => e.Port != number || !e.Address.Equals(address, StringComparison.OrdinalIgnoreCase)).Take(19).ToList();
		updated.Insert(0, new SavedEndpoint { Address = address, Port = number, Password = password });
		try {
			Directory.CreateDirectory(Path.GetDirectoryName(EndpointPath));
			File.WriteAllText(EndpointPath + ".tmp", JsonConvert.SerializeObject(new { SkipTrustPrompt = always || skipTrustPrompt, Servers = updated }));
			File.Move(EndpointPath + ".tmp", EndpointPath, true);
		} catch (Exception e) when (e is IOException or UnauthorizedAccessException) {
			MobileControlsSession.Logger.Warn("Could not save multiplayer address: " + e.Message);
			page = Page.AddServer; notice = T("SettingsCouldNotBeSavedCheckFilePermissionsAndRetry"); return;
		}
		skipTrustPrompt |= always;
		endpoints.Clear(); endpoints.AddRange(updated);
		password = ""; remoteExpanded = true;
		ShowBrowser(); ClampScroll(RemoteTop);
	}
	private void Join(string host, int number, string secret)
	{
		CancelLookup();
		if (IPAddress.TryParse(host, out var ip)) { Connect(ip, host, number, secret); return; }
		notice = Terraria.Localization.Language.GetTextValue("Net.ConnectingTo", host);
		lookup = new CancellationTokenSource(TimeSpan.FromSeconds(10));
		_ = ResolveHost(host, number, secret, lookup, lookup.Token);
	}
	private async Task ResolveHost(string host, int number, string secret, CancellationTokenSource request, CancellationToken token)
	{
		IPAddress ip = null;
		try { ip = (await Dns.GetHostAddressesAsync(host, AddressFamily.InterNetwork, token).ConfigureAwait(false)).FirstOrDefault(); }
		catch (Exception e) when (e is SocketException or OperationCanceledException or ArgumentException) { }
		Main.QueueMainThreadAction(() => {
			if (lookup != request) return;
			CancelLookup();
			if (!Active || page != Page.Browser) return;
			if (ip == null) notice = T("CannotResolveServer");
			else Connect(ip, host, number, secret);
		});
	}
	private void CancelLookup()
	{
		lookup?.Cancel(); lookup?.Dispose(); lookup = null;
	}
	private static void Connect(IPAddress ip, string host, int number, string secret)
	{
		Main.getIP = host; Main.getPort = number.ToString();
		Netplay.ListenPort = number; Netplay.ServerPassword = secret; Main.autoPass = !string.IsNullOrEmpty(secret);
		Netplay.ServerIP = ip; Netplay.ServerIPText = host;
		Main.StartClientGameplay();
	}
	private void StartHost()
	{
		if (AppContext.GetData(integratedHost ? "tMLPocket.StartIntegratedHost" : "tMLPocket.StartDedicatedHost") is not Action start) {
			notice = T("TheHostLauncherIsUnavailableInThisVersion"); return;
		}
		Main.MenuServerMode = SocialAPI.Network == null ? ServerMode.None : ServerMode.Lobby | (inviteOnly ? ServerMode.None : ServerMode.FriendsCanJoin);
		if (!ushort.TryParse(hostPort, out ushort number) || number == 0) { notice = T("PortMustBeBetween1And65535"); return; }
		Netplay.ListenPort = number;
		Netplay.ServerPassword = hostPassword;
		AppContext.SetData("tMLPocket.HostMaxPlayers", maximumPlayers);
		try { start(); }
		catch (Exception e) {
			MobileControlsSession.Logger.Error("Mobile host launch failed", e);
			notice = integratedHost ? e.GetBaseException().Message : T("HostLaunchFailedSeeTheLog");
			Main.menuMode = MobileMenuMode;
		}
		finally { AppContext.SetData("tMLPocket.HostMaxPlayers", null); }
	}
	private void LoadEndpoints()
	{
		endpoints.Clear();
		skipTrustPrompt = false;
		try {
			if (!File.Exists(EndpointPath)) return;
			var data = JToken.Parse(File.ReadAllText(EndpointPath));
			// Earlier releases stored the server array directly.
			var servers = data as JArray ?? (data as JObject)?["Servers"] as JArray;
			skipTrustPrompt = (data as JObject)?["SkipTrustPrompt"]?.Type == JTokenType.Boolean && data.Value<bool>("SkipTrustPrompt");
			if (servers != null) endpoints.AddRange((servers.ToObject<List<SavedEndpoint>>() ?? new())
				.Where(e => e != null && !string.IsNullOrWhiteSpace(e.Address) && e.Port is > 0 and <= 65535).Take(20));
		} catch (Exception e) when (e is IOException or UnauthorizedAccessException or JsonException) { MobileControlsSession.Logger.Warn("Could not read multiplayer addresses: " + e.Message); }
	}
	private sealed class SavedEndpoint
	{
		public string Address { get; set; }
		public int Port { get; set; }
		[JsonIgnore] public string Password { get; set; } = "";
	}
}
