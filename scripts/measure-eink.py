"""Measure one short manual Leaf5 interaction without saving book data or raw logs."""
import argparse
import json
import math
import re
import statistics
import subprocess
import time


def frame_metrics(output):
    durations = []
    headers = []
    for line in output.splitlines():
        if line.startswith("Flags,"):
            headers = line.split(",")
        elif headers and line.startswith("0,"):
            row = dict(zip(headers, line.split(",")))
            try:
                ms = (int(row["FrameCompleted"]) - int(row["IntendedVsync"])) / 1_000_000
            except (KeyError, ValueError):
                continue
            if 0 < ms < 5000:
                durations.append(ms)
    durations.sort()
    jank = re.search(r"Janky frames:\s*(\d+)", output)
    return {
        "sample_frames": len(durations),
        "median_ms": round(statistics.median(durations), 1) if durations else None,
        "p90_ms": round(durations[math.ceil(len(durations) * .9) - 1], 1) if durations else None,
        "gfxinfo_janky_frames": int(jank[1]) if jank else None,
    }


def waveform_metrics(output):
    # Count writes to the vendor API, not physical panel refreshes.
    codes = re.findall(r"onyx (?:setDefaultUpdateMode|refreshScreen)=(\d+) ok(?:=true)?(?=\s|$)", output)
    return {mode: codes.count(code) for mode, code in (
        ("du", "1"), ("gu", "2"), ("regal", "6"), ("gc", "98")
    )}


def battery_charge(output):
    # A device connected to power can gain charge during an interaction.
    if re.search(r"powered:\s*true", output, re.I):
        return None
    if not re.search(r"^\s*status:\s*3\s*$", output, re.M):
        return None
    counter = re.search(r"^\s*Charge counter:\s*(\d+)\s*$", output, re.M)
    return int(counter[1]) if counter and int(counter[1]) > 0 else None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial")
    parser.add_argument("--seconds", default=12, type=int)
    args = parser.parse_args()
    if not 1 <= args.seconds <= 120:
        parser.error("Use a window of 1 to 120 seconds")
    command = [args.adb] + (["-s", args.serial] if args.serial else [])
    package = "io.legato.kazusa.eink.debug"

    def adb(*params):
        return subprocess.check_output(command + list(params), timeout=20).decode(
            "utf-8", errors="replace"
        ).strip()

    pid = adb("shell", "pidof", package)
    if not pid.isdecimal():
        raise SystemExit("Start the core debug app first")
    hz = int(adb("shell", "getconf", "CLK_TCK"))

    def cpu_ticks():
        stat = adb("shell", "run-as", package, "cat", "/proc/" + pid + "/stat")
        fields = stat.rsplit(") ", 1)[1].split()
        return int(fields[11]) + int(fields[12])

    adb("shell", "dumpsys", "gfxinfo", package, "reset")
    since = adb("shell", "date", "+%m-%d\\ %H:%M:%S.%3N")
    before = battery_charge(adb("shell", "dumpsys", "battery"))
    start = cpu_ticks()
    print("Begin interaction", flush=True)
    time.sleep(args.seconds)
    end = cpu_ticks()
    after = battery_charge(adb("shell", "dumpsys", "battery"))
    print("Stop interaction", flush=True)
    if adb("shell", "pidof", package) != pid:
        raise SystemExit("App restarted during measurement")
    stats = frame_metrics(adb("shell", "dumpsys", "gfxinfo", package, "framestats"))
    logs = adb("logcat", "-d", "--pid=" + pid, "-T", since, "-s", "EInkRefresh:D")
    stats.update(cpu_ms=round((end - start) * 1000 / hz), mode_writes=waveform_metrics(logs))
    # Raw device-wide counter delta only. A zero can mean a coarse sensor, not zero use.
    stats["device_charge_drop_uah"] = before - after if before is not None and after is not None else None
    print(json.dumps(stats, indent=2))


if __name__ == "__main__":
    main()
