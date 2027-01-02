#!/usr/bin/python3 -I
"""Steam compatibility tool. Never execute the supplied desktop command."""
import os
import socket
import sys


def main(args, env):
    verb, *command = args or [""]
    if command[:1] == ["--"]:
        command = command[1:]
    if verb in ("getcompatpath", "getnativepath") and command:
        print(command[0])
        return 0
    if verb not in ("run", "waitforexitandrun") or env.get("SteamAppId") != "1281930":
        return 2
    if not command or any(arg.lower() in ("-server", "--server") for arg in command):
        return 2
    names = {os.path.basename(arg).lower() for arg in command}
    if not names.intersection({"start-tmodloader.sh", "tmodloader", "tmodloader.dll"}):
        return 2
    with open("/run/ral/play.endpoint", encoding="ascii") as endpoint:
        session = endpoint.read(64).strip()
    with socket.socket(socket.AF_UNIX) as peer:
        peer.settimeout(30)
        peer.connect("\0tml-play-" + session)
        peer.sendall(b"TML1 1281930 " + session.encode("ascii") + b"\n")
        return 0 if peer.recv(1) == b"A" else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:], os.environ))
