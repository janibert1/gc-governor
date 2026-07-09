# GCGovernor

A small Paper/Bukkit plugin, paired with a host-side Python daemon, that
temporarily boosts CPU clock speed for the duration of each JVM garbage
collection pause, then drops it back down afterwards.

## Background

Horizons SMP normally runs its host CPU with a conservative frequency cap
(via a separate `cpu-freq-cap.service`) to keep thermals/power in check.
The problem: Paper/Bukkit servers are latency-sensitive, and GC pauses are
exactly the moments where extra clock speed helps most — a capped CPU makes
GC pauses (and therefore MSPT spikes) longer than they need to be.

GCGovernor closes that gap: it listens for real JVM garbage-collection
notifications from inside the server process and, for just the duration of
each GC pause, asks a small host-side daemon to lift the CPU frequency cap.
Once the pause ends, the cap drops back to its normal (safe) value. The
server spends the vast majority of its time at the low, safe frequency, and
only spikes to the higher one while the JVM is actually stopped-the-world
collecting.

## How it works

The project has two parts:

1. **`GCGovernor` (the plugin)** — a `JavaPlugin` that, on `onEnable`,
   registers itself as a `NotificationListener` on every
   `GarbageCollectorMXBean` exposed by the JVM (via
   `java.lang.management` / `com.sun.management`). Every time the JVM fires
   a `GARBAGE_COLLECTION_NOTIFICATION`:
   - if the notification represents the **start** of a GC pause, it sends a
     single UDP byte `0x01` ("boost") to the daemon;
   - if it represents the **end** of a GC pause, it sends `0x00` ("drop")
     instead.

   The plugin does no CPU/frequency manipulation itself — Java running as
   an unprivileged Minecraft server process can't write to
   `/sys/devices/system/cpu/...` anyway. It only ever emits 1-byte UDP
   signals. On `onDisable` it unregisters its GC listeners and closes the
   socket.

2. **`gc-governor.py` (the daemon)** — a standalone Python script meant to
   run on the **host** (not inside the game server's container/JVM,
   though it can run inside the same Docker/Pterodactyl network as the
   server, since the plugin talks to it over UDP). It listens on UDP port
   `7878` and, for every signal received, writes the corresponding CPU
   frequency to every `scaling_max_freq` file it can find under
   `/sys/devices/system/cpu/cpufreq/policy*/`:
   - `0x01` → `3900000` (3.9 GHz, "boost" ceiling)
   - `0x00` → `2800000` (2.8 GHz, the normal safe cap, matching
     `cpu-freq-cap.service`)

   Writing to `scaling_max_freq` requires root (or equivalent
   `CAP_SYS_ADMIN`/sysfs write permissions), so the daemon must run with
   sufficient privileges on the host — it is **not** something the plugin
   jar can do on its own.

No config, chat commands, or permissions are exposed in-game; this is a
purely background/ops plugin. There's also no authentication on the UDP
channel — anything that can reach the daemon's UDP port can send it a
boost/drop signal, so bind/firewall it accordingly if the daemon isn't
reachable only from the trusted Docker bridge.

## Building

Requires JDK 21 and Maven.

```bash
mvn package
```

The compiled plugin jar will be at `target/gc-governor-1.0.jar`.

Note: the build passes `--add-exports=jdk.management/com.sun.management=ALL-UNNAMED`
to the compiler, since the plugin uses the internal
`com.sun.management.GarbageCollectionNotificationInfo` API to read GC
details.

## Installing the plugin

1. Build the jar (above), or grab it from a release.
2. Drop `gc-governor-1.0.jar` into your Paper server's `plugins/` folder.
3. Start the server once to generate `plugins/GCGovernor/config.yml`.
4. Edit the config (see below) so `daemon-host` points at wherever
   `gc-governor.py` is listening, then restart/reload.

### Plugin configuration (`config.yml`)

```yaml
# IP of the gc-governor daemon (host machine).
# If running inside Docker (e.g. Pterodactyl), use the Docker bridge gateway IP
# instead of 127.0.0.1 — find it with: docker inspect <container> | grep Gateway
daemon-host: "172.18.0.1"
daemon-port: 7878
```

- `daemon-host` — IP/hostname of the machine running `gc-governor.py`. If
  the Minecraft server runs in a Docker container (e.g. under Pterodactyl)
  and the daemon runs on the host, use the Docker bridge gateway IP rather
  than `127.0.0.1`.
- `daemon-port` — UDP port the daemon listens on (default `7878`).

## Running the daemon

`gc-governor.py` has no dependencies beyond the Python 3 standard library.
It must run with permission to write to `/sys/devices/system/cpu/cpufreq/policy*/scaling_max_freq`
(typically root), and needs `cpufreq` support available on the host kernel.

```bash
sudo python3 gc-governor.py
```

In production, run it as a systemd service (or similar) on the host so it
starts before the game server and restarts automatically. If no
`scaling_max_freq` paths are found under `/sys/devices/system/cpu/cpufreq/`,
the daemon logs an error and exits — cpufreq isn't available/exposed on
that host.

## Requirements

- Java 21+
- Paper 26.1.2 (or compatible API version)
- A Linux host with `cpufreq` support for the daemon
