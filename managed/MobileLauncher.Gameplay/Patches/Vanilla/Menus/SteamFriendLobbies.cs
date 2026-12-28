using System;
using System.Collections.Generic;
using System.Linq;
using Steamworks;

namespace MobileJoystick;

internal sealed class SteamFriendLobbies
{
    internal readonly record struct Room(string Name, ulong Lobby);
    internal readonly List<Room> Rooms = new();
    private long refreshAt;

    internal static bool IsTmlLobby(ulong game, ulong lobby) => game == 1281930 && lobby != 0;

    internal void Update()
    {
        var now = Environment.TickCount64;
        if (now < refreshAt) return;
        refreshAt = now + 10000;
        Rooms.Clear();
        if (!SteamUser.BLoggedOn()) return;
        const EFriendFlags flags = EFriendFlags.k_EFriendFlagImmediate;
        var count = SteamFriends.GetFriendCount(flags);
        for (var i = 0; i < count; i++) {
            var friend = SteamFriends.GetFriendByIndex(i, flags);
            if (!SteamFriends.GetFriendGamePlayed(friend, out var info) ||
                !IsTmlLobby(info.m_gameID.m_GameID, info.m_steamIDLobby.m_SteamID) ||
                !info.m_steamIDLobby.IsLobby()) continue;
            var name = SteamFriends.GetFriendPersonaName(friend) ?? string.Empty;
            Rooms.Add(new Room(new string(name.Where(c => !char.IsControl(c)).Take(48).ToArray()),
                info.m_steamIDLobby.m_SteamID));
        }
    }
}
