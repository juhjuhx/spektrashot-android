#!/usr/bin/env python3
"""PTC-FILM-MECHANISM-01 — 原創機械音效產生器（可重建源檔）。

全部聲音由本檔案以合成方式產生：沒有取樣任何商業 App、相機音效庫或
第三方錄音。因此 res/raw/*.ogg 的授權與 App 一致（見 LICENSE），
只需保留本檔即可完整重建，滿足「可重建美術源檔」要求。

用法（repo 根目錄）：
    python design/filmbody/audio/make_audio.py            # 產生 ogg 到 res/raw
    python design/filmbody/audio/make_audio.py --wav-only # 只留 wav 供試聽

設計原則（對應規格 T4 的 cue 表）：
    * 每個部件是不同波形，不是同一個 Click。
    * 半按＝單輕段；快門＝壓下＋回彈兩段簾幕；寫入成功＝獨立克制確認音。
    * 過片 tick 極短且限頻；回捲是柔和連續摩擦。
    * 全部單聲道 22.05kHz，SoundPool 預載，總長度極小。
"""
import argparse
import math
import os
import random
import struct
import subprocess
import sys
import wave

SR = 22050
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "..",
                   "app", "src", "main", "res", "raw")


def env(i, n, attack, decay):
    """簡單 AD 包絡；attack/decay 以秒計。"""
    t = i / SR
    a = max(attack, 1e-5)
    d = max(decay, 1e-5)
    up = min(1.0, t / a)
    down = math.exp(-t / d)
    return up * down


def noise(rng, n):
    return [rng.uniform(-1.0, 1.0) for _ in range(n)]


def lowpass(sig, alpha):
    out, prev = [], 0.0
    for x in sig:
        prev += alpha * (x - prev)
        out.append(prev)
    return out


def highpass(sig, alpha):
    return [x - y for x, y in zip(sig, lowpass(sig, alpha))]


def click(rng, dur, tone_hz, noise_mix, decay):
    n = int(SR * dur)
    nz = lowpass(noise(rng, n), 0.35)
    out = []
    for i in range(n):
        e = env(i, n, 0.0008, decay)
        body = math.sin(2 * math.pi * tone_hz * i / SR)
        ring = math.sin(2 * math.pi * tone_hz * 2.71 * i / SR) * 0.35
        out.append((body * (1 - noise_mix) + nz[i] * noise_mix + ring * 0.2) * e)
    return out


def mix(*tracks):
    n = max(len(t) for t in tracks)
    out = [0.0] * n
    for t in tracks:
        for i, v in enumerate(t):
            out[i] += v
    return out


def at(sig, offset_s):
    pad = int(SR * offset_s)
    return [0.0] * pad + list(sig)


def norm(sig, peak=0.82):
    m = max(1e-9, max(abs(x) for x in sig))
    return [x * peak / m for x in sig]


def fade_tail(sig, ms=6):
    k = min(len(sig), int(SR * ms / 1000))
    for i in range(k):
        sig[len(sig) - 1 - i] *= i / k
    return sig


def write_wav(path, sig):
    with wave.open(path, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SR)
        frames = b"".join(struct.pack("<h", int(max(-1, min(1, x)) * 32767)) for x in sig)
        w.writeframes(frames)


def sounds():
    rng = random.Random(43)  # 固定種子 → 可重建位元相同的源檔
    s = {}

    # 退片解鎖：短促金屬勾簧
    s["fb_unlock"] = click(rng, 0.055, 2350, 0.45, 0.010)
    # 開背到位：空腔較鬆，單拍
    s["fb_door_open"] = mix(click(rng, 0.085, 320, 0.7, 0.028),
                            at([x * 0.35 for x in click(rng, 0.05, 140, 0.6, 0.02)], 0.018))
    # 裝卷入槽：低沉落座，較重短擊
    s["fb_seat"] = mix(click(rng, 0.11, 130, 0.55, 0.032),
                       at([x * 0.5 for x in click(rng, 0.07, 92, 0.5, 0.03)], 0.02))
    # 拉片到收片軸：短紙擦 + 輕 tick
    paper = [x * 0.30 for x in highpass(noise(rng, int(SR * 0.16)), 0.55)]
    paper = [v * env(i, len(paper), 0.006, 0.045) for i, v in enumerate(paper)]
    s["fb_thread"] = fade_tail(mix(paper, at(click(rng, 0.03, 1800, 0.6, 0.008), 0.10)))
    # 合背：兩段卡榫，前輕後重
    s["fb_latch"] = fade_tail(mix(click(rng, 0.045, 900, 0.5, 0.012),
                                  at(click(rng, 0.075, 620, 0.45, 0.022), 0.055)))
    # 半按：單輕段短行程（不是成片聲）
    s["fb_half_press"] = click(rng, 0.045, 1500, 0.5, 0.012)
    # 快門：壓下 + 回彈兩段簾幕
    s["fb_shutter"] = fade_tail(mix(click(rng, 0.045, 3200, 0.75, 0.006),
                                    at([x * 0.55 for x in click(rng, 0.05, 2100, 0.6, 0.010)], 0.030)))
    # 過片棘輪：跨齒低幅 tick
    s["fb_tick"] = click(rng, 0.026, 2600, 0.65, 0.005)
    # 止擋
    s["fb_end_stop"] = click(rng, 0.055, 700, 0.4, 0.016)
    # 回捲：柔和連續摩擦
    n = int(SR * 0.9)
    fr = lowpass(noise(rng, n), 0.08)
    s["fb_rewind"] = fade_tail([fr[i] * (0.55 + 0.12 * math.sin(i / 900.0))
                                * min(1.0, (n - i) / (SR * 0.25)) * 0.5 for i in range(n)], 120)
    # 回捲收尾
    s["fb_rewind_stop"] = mix(click(rng, 0.06, 480, 0.4, 0.020),
                              at([x * 0.4 for x in click(rng, 0.05, 260, 0.4, 0.024)], 0.03))
    # 拒絕／失敗：鈍阻，不是成功音
    n = int(SR * 0.13)
    dull = lowpass(noise(rng, n), 0.10)
    s["fb_reject"] = [dull[i] * env(i, n, 0.002, 0.038) * 0.9 for i in range(n)]
    # 寫入成功：克制的確認音，明確不同於快門
    n = int(SR * 0.09)
    s["fb_confirm"] = [math.sin(2 * math.pi * 880 * i / SR) * env(i, n, 0.003, 0.030) * 0.55
                       + math.sin(2 * math.pi * 1320 * i / SR) * env(i, n, 0.003, 0.018) * 0.18
                       for i in range(n)]
    # 刻度 detent：極短的機械感
    s["fb_detent"] = click(rng, 0.018, 2900, 0.7, 0.004)

    return {k: fade_tail(norm(v, 0.78)) for k, v in s.items()}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--wav-only", action="store_true")
    ap.add_argument("--out", default=OUT)
    a = ap.parse_args()
    out = os.path.abspath(a.out)
    os.makedirs(out, exist_ok=True)
    for name, sig in sounds().items():
        wav = os.path.join(out, name + ".wav")
        write_wav(wav, sig)
        if not a.wav_only:
            ogg = os.path.join(out, name + ".ogg")
            subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", wav,
                            "-c:a", "libvorbis", "-q:a", "3", "-ar", str(SR), "-ac", "1", ogg],
                           check=True)
            os.remove(wav)
            print("%-16s %6d B" % (os.path.basename(ogg), os.path.getsize(ogg)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
