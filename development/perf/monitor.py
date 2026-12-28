"""Read-only Windows monitor. Pass only the isolated QA client's PID and run folder."""
import argparse
import csv
import ctypes as c
import json
import math
import os
from pathlib import Path
import sys
import time
import winreg


U32, U64, Ptr = c.c_uint32, c.c_uint64, c.c_void_p
MIB = 1 << 20
K = c.WinDLL("kernel32", use_last_error=True)
K.OpenProcess.restype = Ptr
K.WaitForSingleObject.restype = U32


class Util(c.Structure):
    _fields_ = [("gpu", U32), ("memory", U32)]


class Mem(c.Structure):
    _fields_ = [("total", U64), ("free", U64), ("used", U64)]


class ProcMem(c.Structure):
    _fields_ = [("size", U32), ("faults", U32)] + [
        (k, c.c_size_t) for k in "peakWS ws peakPooled pooled peakNP np pageFile peakPF private".split()
    ]


class Value(c.Structure):
    _fields_ = [("status", U32), ("n", c.c_double)]


class Item(c.Structure):
    _fields_ = [("name", c.c_wchar_p), ("value", Value)]


def checked(valid):
    if not valid:
        raise c.WinError(c.get_last_error())


def mib(n):
    return round(n / MIB, 2)


def cpu(handle):
    t = [U64() for _ in range(7)]
    checked(K.GetSystemTimes(*[c.byref(i) for i in t[:3]]))
    checked(K.GetProcessTimes(handle, *[c.byref(i) for i in t[3:]]))
    idle, k, u, _, _, pk, pu = (i.value for i in t)
    return k + u, idle, pk + pu


def machine():
    with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, r"HARDWARE\DESCRIPTION\System\CentralProcessor\0") as key:
        model, _ = winreg.QueryValueEx(key, "ProcessorNameString")
    ram = (U64 * 8)()
    ram[0] = c.sizeof(ram)
    checked(K.GlobalMemoryStatusEx(c.byref(ram)))
    return dict(os="Windows " + ".".join(map(str, sys.getwindowsversion()[:3])),
                cpu=model.strip(), logical_cpus=os.cpu_count(), ram_total_MiB=mib(ram[1]),
                shared_host=True, gpu_scope="NVML whole adapter, shared with other applications",
                process_gpu_scope="PDH dedicated usage across adapters, busiest per-process 3D engine")


class Nvidia:
    """NVML has no per-process GPU utilization guarantee under WDDM."""
    def __init__(self, index, info):
        self.device = Ptr()
        self.lib = None
        try:
            lib = c.WinDLL(str(Path(os.environ["SystemRoot"]) / "System32" / "nvml.dll"))
            status = lib.nvmlInit_v2()
            if status:
                raise OSError(f"nvmlInit_v2 status {status}")
            self.lib = lib
            status = lib.nvmlDeviceGetHandleByIndex_v2(index, c.byref(self.device))
            if status:
                raise OSError(f"nvmlDeviceGetHandleByIndex_v2 status {status}")
            info["nvml_index"] = index
            name, driver, mem = c.create_string_buffer(128), c.create_string_buffer(128), Mem()
            if not lib.nvmlDeviceGetName(self.device, name, len(name)):
                info["gpu"] = name.value.decode("utf-8", errors="replace")
            if not lib.nvmlSystemGetDriverVersion(driver, len(driver)):
                info["driver"] = driver.value.decode("utf-8", errors="replace")
            if not lib.nvmlDeviceGetMemoryInfo(self.device, c.byref(mem)):
                info["vram_total_MiB"] = mib(mem.total)
        except (OSError, AttributeError) as exc:
            info["nvml_error"] = str(exc)
            self.close()

    def read(self):
        if not self.lib:
            return {}
        gpu, mem, temp, power = Util(), Mem(), U32(), U32()
        result = {}
        if not self.lib.nvmlDeviceGetUtilizationRates(self.device, c.byref(gpu)):
            result["gpu_all_pct"] = gpu.gpu
        if not self.lib.nvmlDeviceGetMemoryInfo(self.device, c.byref(mem)):
            result["vram_all_MiB"] = mib(mem.used)
        if not self.lib.nvmlDeviceGetTemperature(self.device, 0, c.byref(temp)):
            result["temp_C"] = temp.value
        if not self.lib.nvmlDeviceGetPowerUsage(self.device, c.byref(power)):
            result["power_W"] = round(power.value / 1000, 2)
        return result

    def close(self):
        if self.lib:
            self.lib.nvmlShutdown()
            self.lib = None


class ProcessGpu:
    def __init__(self, pid, info):
        self.lib = c.WinDLL("pdh")
        self.query = Ptr()
        self.prefix = f"pid_{pid}_"
        self.counters = {}
        status = self.lib.PdhOpenQueryW(None, 0, c.byref(self.query))
        if status:
            info["pdh_error"] = status
            return
        for name, path in {
            "vram_process_MiB": r"\GPU Process Memory(*)\Dedicated Usage",
            "gpu_process_3d_pct": r"\GPU Engine(*)\Utilization Percentage",
        }.items():
            counter = Ptr()
            status = self.lib.PdhAddEnglishCounterW(self.query, path, 0, c.byref(counter))
            if status:
                info["pdh_error_" + name] = status
            else:
                self.counters[name] = counter
        self.lib.PdhCollectQueryData(self.query)  # prime rate counters

    def read(self):
        if not self.counters or self.lib.PdhCollectQueryData(self.query):
            return {}
        result = {}
        for name, counter in self.counters.items():
            size, count = U32(), U32()
            read = self.lib.PdhGetFormattedCounterArrayW
            read(counter, 0x200, c.byref(size), c.byref(count), None)
            if not size.value:
                continue
            data = c.create_string_buffer(size.value)
            if read(counter, 0x200, c.byref(size), c.byref(count), data):
                continue
            items = c.cast(data, c.POINTER(Item))
            values = []
            for i in range(count.value):
                item = items[i]
                key = item.name
                if not key or not key.startswith(self.prefix) or item.value.status not in (0, 1):
                    continue
                if name == "gpu_process_3d_pct" and "_engtype_3d" not in key.lower():
                    continue
                if math.isfinite(item.value.n) and item.value.n >= 0:
                    values.append(item.value.n)
            if values:
                result[name] = mib(sum(values)) if name == "vram_process_MiB" else round(max(values), 2)
        return result

    def close(self):
        if self.query:
            self.lib.PdhCloseQuery(self.query)


COLUMNS = ("epoch_ns,epoch_ms,dt_ms,read_ms,pid,cpu_process_pct,cpu_all_pct,gpu_all_pct,"
           "gpu_process_3d_pct,vram_process_MiB,vram_all_MiB,rss_MiB,private_commit_MiB,"
           "ram_all_MiB,temp_C,power_W").split(",")


def main(pid, path, adapter=0, interval=500):
    """Wait only on a read-only process handle. Never signal, launch, or terminate it."""
    info = machine()
    info.update(pid=pid, interval_ms=interval)
    # SYNCHRONIZE | PROCESS_QUERY_LIMITED_INFORMATION
    handle = Ptr(K.OpenProcess(0x101000, False, pid))
    checked(handle)
    nv = pdh = None
    try:
        nv, pdh = Nvidia(adapter, info), ProcessGpu(pid, info)
        with (path / "hardware.json").open("x", encoding="utf-8") as file:
            json.dump(info, file, ensure_ascii=False, indent=2)
        mem, ram = ProcMem(), (U64 * 8)()
        mem.size, ram[0] = c.sizeof(mem), c.sizeof(ram)
        last, t0 = cpu(handle), time.monotonic_ns()
        with (path / "sensors.csv").open("x", newline="", encoding="utf-8") as file:
            out = csv.DictWriter(file, fieldnames=COLUMNS)
            out.writeheader()
            file.flush()
            while True:
                timeout = max(1, interval - (time.monotonic_ns() - t0) // 1_000_000)
                status = K.WaitForSingleObject(handle, timeout)
                if status == 0:
                    break
                checked(status == 258)
                begin = time.monotonic_ns()
                now = cpu(handle)
                total, idle, used = (a - b for a, b in zip(now, last))
                if not K.K32GetProcessMemoryInfo(handle, c.byref(mem), mem.size):
                    err = c.get_last_error()
                    if K.WaitForSingleObject(handle, 0) == 0:
                        break
                    raise c.WinError(err)
                checked(K.GlobalMemoryStatusEx(c.byref(ram)))
                row = dict(pid=pid, dt_ms=round((begin - t0) / 1e6, 3), rss_MiB=mib(mem.ws),
                           private_commit_MiB=mib(mem.private), ram_all_MiB=mib(ram[1] - ram[2]))
                if total > 0:
                    row.update(cpu_process_pct=round(100 * used / total, 2),
                               cpu_all_pct=round(100 * (1 - idle / total), 2))
                row.update(nv.read())
                row.update(pdh.read())
                cost = time.monotonic_ns() - begin
                stamp = time.time_ns() - cost // 2
                out.writerow(dict(row, epoch_ns=stamp, epoch_ms=stamp // 1_000_000, read_ms=round(cost / 1e6, 3)))
                file.flush()
                last, t0 = now, begin
    finally:
        if pdh:
            pdh.close()
        if nv:
            nv.close()
        K.CloseHandle(handle)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("pid", type=int)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--adapter", type=int, default=0)
    args = parser.parse_args()
    main(args.pid, args.directory, args.adapter)
