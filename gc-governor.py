#!/usr/bin/env python3
"""
gc-governor daemon — receives UDP signals from the GCGovernor Bukkit plugin
and writes CPU frequency limits directly to the kernel sysfs.

Signal 0x01 (GC starting) → boost to FREQ_HIGH
Signal 0x00 (GC ended)    → drop back to FREQ_LOW
"""
import socket
import glob
import sys

LISTEN_HOST = "0.0.0.0"
LISTEN_PORT = 7878
FREQ_HIGH   = "3900000"  # 3.9 GHz — max boost during GC
FREQ_LOW    = "2800000"  # 2.8 GHz — safe cap (matches cpu-freq-cap.service)

FREQ_PATHS  = glob.glob("/sys/devices/system/cpu/cpufreq/policy*/scaling_max_freq")

def set_freq(freq: str):
    for path in FREQ_PATHS:
        try:
            with open(path, "w") as f:
                f.write(freq)
        except OSError as e:
            print(f"[gc-governor] Failed to write {path}: {e}", flush=True)

def main():
    if not FREQ_PATHS:
        print("[gc-governor] No cpufreq policy paths found — is cpufreq available?", flush=True)
        sys.exit(1)

    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.bind((LISTEN_HOST, LISTEN_PORT))
    print(f"[gc-governor] Listening on UDP {LISTEN_PORT}, controlling {len(FREQ_PATHS)} CPU policy(ies)", flush=True)

    while True:
        data, addr = sock.recvfrom(1)
        if data[0] == 1:
            set_freq(FREQ_HIGH)
        else:
            set_freq(FREQ_LOW)

if __name__ == "__main__":
    main()
