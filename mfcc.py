"""Speaker voiceprint: MFCC frame vectors + nearest-frame (VQ) scoring.

Python mirror of Voiceprint.kt. Same constants, same maths, so the demo here and
the app on the phone produce the same numbers.
"""
import wave
import numpy as np

SR = 16000
FRAME = 400      # 25 ms
HOP = 160        # 10 ms
NFFT = 512
NMEL = 26
NCEP = 19        # c1..c19 (c0 is loudness, dropped)
FMIN, FMAX = 20.0, 7600.0
MAX_FRAMES = 250   # frames kept per recording
TOPK = 3           # best-matching enrolled frames averaged per test frame


def read_wav(path):
    with wave.open(path, "rb") as w:
        nch, sw, sr, n = w.getnchannels(), w.getsampwidth(), w.getframerate(), w.getnframes()
        raw = w.readframes(n)
    if sw == 2:
        x = np.frombuffer(raw, dtype="<i2").astype(np.float32) / 32768.0
    elif sw == 4:
        x = np.frombuffer(raw, dtype="<i4").astype(np.float32) / 2147483648.0
    elif sw == 1:
        x = (np.frombuffer(raw, dtype=np.uint8).astype(np.float32) - 128.0) / 128.0
    else:
        raise ValueError("unsupported sample width %d" % sw)
    if nch > 1:
        x = x.reshape(-1, nch).mean(axis=1)
    if sr != SR:
        x = resample(x, sr, SR)
    return x, SR


def resample(x, sr_in, sr_out):
    if sr_in == sr_out:
        return x
    n_out = int(round(len(x) * sr_out / sr_in))
    t_in = np.arange(len(x)) / sr_in
    t_out = np.arange(n_out) / sr_out
    return np.interp(t_out, t_in, x).astype(np.float32)


def _mel(f):
    return 2595.0 * np.log10(1.0 + f / 700.0)


def _mel_inv(m):
    return 700.0 * (10.0 ** (m / 2595.0) - 1.0)


def _filterbank():
    hz = _mel_inv(np.linspace(_mel(FMIN), _mel(FMAX), NMEL + 2))
    bins = np.floor((NFFT + 1) * hz / SR).astype(int)
    fb = np.zeros((NMEL, NFFT // 2 + 1), dtype=np.float32)
    for i in range(NMEL):
        lo, mid, hi = bins[i], max(bins[i + 1], bins[i] + 1), bins[i + 2]
        hi = max(hi, mid + 1)
        for k in range(lo, mid):
            fb[i, k] = (k - lo) / (mid - lo)
        for k in range(mid, hi):
            fb[i, k] = (hi - k) / (hi - mid)
    return fb


_FB = _filterbank()
_DCT = np.array([[np.cos(np.pi * n * (m + 0.5) / NMEL) for m in range(NMEL)]
                 for n in range(1, NCEP + 1)], dtype=np.float32)


def _frames(x):
    if len(x) < FRAME:
        x = np.pad(x, (0, FRAME - len(x)))
    n = 1 + (len(x) - FRAME) // HOP
    idx = np.arange(FRAME)[None, :] + HOP * np.arange(n)[:, None]
    return x[idx]


def frame_mfcc(x):
    """Per-frame cepstra c1..c19, shape (frames, NCEP)."""
    x = np.append(x[0], x[1:] - 0.97 * x[:-1])            # pre-emphasis
    fr = _frames(x) * np.hamming(FRAME)[None, :]
    spec = np.abs(np.fft.rfft(fr, NFFT)) ** 2 / NFFT
    return np.log(spec @ _FB.T + 1e-10) @ _DCT.T


def frame_vectors(x):
    """CMN + per-coefficient spread + L2 per frame -> unit frames for cosine."""
    if len(x) < SR // 4:
        return None
    c = frame_mfcc(x)
    keep = np.where(np.abs(c).sum(axis=1) > 1e-6)[0]
    if len(keep) < 20:
        return None
    c = c[keep]
    c = c - c.mean(axis=0, keepdims=True)
    c = c / (c.std(axis=0, keepdims=True) + 1e-6)
    if len(c) > MAX_FRAMES:
        c = c[np.linspace(0, len(c) - 1, MAX_FRAMES).astype(int)]
    return (c / (np.linalg.norm(c, axis=1, keepdims=True) + 1e-9)).astype(np.float32)


def score(enrolled, test):
    """Mean over test frames of the best TOPK matches among enrolled frames."""
    if enrolled is None or test is None or len(test) == 0:
        return 0.0
    sim = test @ enrolled.T                       # (test frames, enrolled frames)
    k = min(TOPK, sim.shape[1])
    return float(np.mean(np.sort(sim, axis=1)[:, -k:].mean(axis=1)))


def quality(x):
    """Reject silence / clipping before trusting a voiceprint."""
    if len(x) < SR // 4:
        return "too short (<0.25 s)"
    rms = float(np.sqrt(np.mean(x ** 2)))
    if rms < 0.005:
        return "too quiet (rms %.4f)" % rms
    if float(np.max(np.abs(x))) > 0.999:
        return "clipping"
    return None
