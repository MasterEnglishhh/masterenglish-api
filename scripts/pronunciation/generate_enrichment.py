"""Generate reusable MP3 pronunciation files and manifest for vocab enrichment (masterenglish-vocab-enrich-v1)."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import urllib.request
import wave

VOICE = "en_GB-cori-high"
REVISION = "e7229f7d33a10e145e109b886d661984201ac3c4"
MODEL_SHA256 = "470b4dd634c98f8a4850d7626ffc3dfc90774628eeef6605a6dd8f88f30a5903"
VOICE_PATH = "en/en_GB/cori/high"
BASE = f"https://huggingface.co/rhasspy/piper-voices/resolve/{REVISION}/{VOICE_PATH}"
CARD = f"https://huggingface.co/rhasspy/piper-voices/blob/{REVISION}/{VOICE_PATH}/MODEL_CARD"


def sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def safe_filename(external_key: str) -> str:
    cleaned = re.sub(r"[^a-zA-Z0-9_-]+", "_", external_key).strip("_")
    return f"{cleaned or 'word'}.mp3"


def ensure_model(model_dir: Path) -> Path:
    model_dir.mkdir(parents=True, exist_ok=True)
    for filename in [f"{VOICE}.onnx", f"{VOICE}.onnx.json", "MODEL_CARD"]:
        destination = model_dir / filename
        if not destination.exists():
            print(f"Downloading {filename}", flush=True)
            temporary = destination.with_suffix(destination.suffix + ".partial")
            with urllib.request.urlopen(f"{BASE}/{filename}", timeout=300) as response:
                with temporary.open("wb") as output:
                    while chunk := response.read(1024 * 1024):
                        output.write(chunk)
            temporary.replace(destination)
    model_path = model_dir / f"{VOICE}.onnx"
    if sha256(model_path) != MODEL_SHA256:
        raise ValueError("Voice model checksum mismatch; remove the corrupt model and download again.")
    return model_path


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--input", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--model-dir", type=Path, default=None)
    args = parser.parse_args()

    payload = json.loads(args.input.read_text(encoding="utf-8-sig"))
    raw_entries = payload["entries"] if isinstance(payload, dict) else payload
    namespace = payload.get("namespace", "vi_en_500_v1") if isinstance(payload, dict) else "vi_en_500_v1"
    dictionary_source = payload.get("dictionarySource") if isinstance(payload, dict) else None

    args.output.mkdir(parents=True, exist_ok=True)
    model_dir = args.model_dir or (args.output / "model")
    model_path = ensure_model(model_dir)

    from piper import PiperVoice
    voice = PiperVoice.load(str(model_path))

    manifest_entries = []
    for raw in raw_entries:
        external_key = raw["externalKey"]
        lemma = raw["lemma"]
        mp3_name = safe_filename(external_key)
        mp3 = args.output / mp3_name
        if not mp3.exists():
            wav = args.output / f"{mp3.stem}.wav"
            with wave.open(str(wav), "wb") as output:
                voice.synthesize_wav(lemma + ".", output)
            subprocess.run([
                "ffmpeg", "-hide_banner", "-loglevel", "error", "-y",
                "-i", str(wav), "-ac", "1", "-codec:a", "libmp3lame",
                "-b:a", "96k", "-af", "loudnorm=I=-18:TP=-1.5:LRA=11",
                str(mp3),
            ], check=True)
            wav.unlink()

        probe = subprocess.run([
            "ffprobe", "-v", "error", "-show_entries", "format=duration",
            "-of", "json", str(mp3),
        ], check=True, capture_output=True, text=True)
        duration = round(float(json.loads(probe.stdout)["format"]["duration"]) * 1000)
        if not 100 <= duration <= 30000:
            raise ValueError(f"Invalid pronunciation duration: {lemma} ({duration}ms)")

        item = {
            "externalKey": external_key,
            "lemma": lemma,
            "audioFile": mp3_name,
            "durationMs": duration,
            "sha256": sha256(mp3),
        }
        if raw.get("ipa"):
            item["ipa"] = raw["ipa"]
        if raw.get("senses"):
            item["senses"] = raw["senses"]
        manifest_entries.append(item)
        print(f"Prepared {external_key} ({lemma}, {duration}ms)", flush=True)

    manifest = {
        "schemaVersion": 1,
        "bundleType": "masterenglish-vocab-enrich-v1",
        "namespace": namespace,
        "locale": "en-GB",
        "voiceId": VOICE,
        "modelRevision": REVISION,
        "modelSha256": MODEL_SHA256,
        "sourceUrl": CARD,
        "licenseCode": "PIPER_MODEL_CARD_PUBLIC_DOMAIN_DATASET",
        "attribution": (
            "Synthetic speech generated locally with Piper 1.8.0, en_GB-cori-high. "
            "Voice by Bryce Beattie, trained on public-domain LibriVox recordings. "
            "This is computer-generated pronunciation, not a human dictionary recording."
        ),
        "entries": manifest_entries,
    }
    if dictionary_source:
        manifest["dictionarySource"] = dictionary_source

    (args.output / "manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    print(f"Completed {len(manifest_entries)} enrichment entries.", flush=True)


if __name__ == "__main__":
    main()
