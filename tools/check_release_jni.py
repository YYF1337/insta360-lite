"""Check native SDK method lookups against the minified APK, including private accessors."""

import argparse
from pathlib import Path
import re
import subprocess
import tempfile
from zipfile import ZipFile


CONFIG_READERS = {
    (name, "(Ljava/lang/String;)" + result)
    for name, result in {
        "has": "Z", "getBoolean": "Z", "getInt": "I", "getDouble": "D",
        "getIntArray": "[I", "getDoubleArray": "[D", "getString": "Ljava/lang/String;",
    }.items()
}
EXPECTED = {
    "arvbmg/render/NewStabilization/BMGRuntimeStabilization$DynamicConfigParam": CONFIG_READERS,
    "graphicpath/render/util/SequenceStabilizer$DynamicConfigParam": CONFIG_READERS,
    "arvbmg/exporter2/IOSourceParam": {
        ("isEnableHttpReconnect", "()Z"),
        ("getHttpReconnectDelayMaxMs", "()I"),
        ("getTcpTransferTimeoutMs", "()I"),
    },
}


def inspect(dexdump, dex, missing):
    current = name = descriptor = None
    with subprocess.Popen([dexdump, str(dex)], stdout=subprocess.PIPE) as process:
        for line in process.stdout:
            if b"Class descriptor" in line:
                current = missing.get(line.split(b"'")[1].decode("utf-8", "replace"))
                name = descriptor = None
            elif current:
                field = line.lstrip()
                if field.startswith(b"name "):
                    name = field.split(b"'")[1].decode("utf-8", "replace")
                elif field.startswith(b"type "):
                    descriptor = field.split(b"'")[1].decode("utf-8", "replace")
                elif field.startswith(b"access ") and b"STATIC" not in field:
                    current.discard((name, descriptor))
        if process.wait():
            raise SystemExit(f"dexdump failed for {dex.name}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--dexdump", default="dexdump")
    args = parser.parse_args()
    missing = {f"Lcom/arashivision/{name};": set(methods) for name, methods in EXPECTED.items()}
    # Extract one file at a time. Windows dexdump cannot always mmap compressed APK entries.
    with ZipFile(args.apk) as apk:
        for name in apk.namelist():
            if re.fullmatch(r"classes[0-9]*\.dex", name):
                dex = tempfile.NamedTemporaryFile(suffix=".dex", delete=False)
                try:
                    with dex:
                        dex.write(apk.read(name))
                    inspect(args.dexdump, Path(dex.name), missing)
                finally:
                    Path(dex.name).unlink(missing_ok=True)
    errors = [f"{cls} -> {name}{desc}" for cls, methods in missing.items() for name, desc in sorted(methods)]
    if errors:
        raise SystemExit("Missing JNI instance methods:\n" + "\n".join(errors))
    print(f"Checked {sum(map(len, EXPECTED.values()))} JNI instance methods in {args.apk.name}")


if __name__ == "__main__":
    main()
