#!/usr/bin/env python3
"""Read one Android report or one short trace and put it in Download on the same device."""
import argparse
import os
from pathlib import Path
import subprocess
import sys
import tempfile


def main():
    parser = argparse.ArgumentParser(description="Acquisizione facoltativa per Sonda, senza root")
    parser.add_argument("tipo", choices=("report", "traccia"))
    parser.add_argument("-s", "--serial", help="dispositivo da adb devices, necessario se ne usi più di uno")
    args = parser.parse_args()
    adb = ["adb"]
    if args.serial:
        adb += ["-s", args.serial]

    def capture(*command, data=None, timeout=60):
        return subprocess.run(adb + list(command), input=data, check=True, stdout=subprocess.PIPE,
                              timeout=timeout).stdout

    # Without a serial, adb itself refuses an ambiguous choice or an unauthorized device.
    if capture("get-state").strip() != b"device":
        sys.exit("Collega e autorizza il telefono.")
    if args.tipo == "report":
        command = 'echo "# sonda_epoch_ms=$(date +%s%3N)"; dumpsys -t 25 batterystats -c --charged'
        output = capture("shell", "-T", command)
        stamp = output.splitlines()[0].partition(b"=")[2] if output else b""
        if len(stamp) != 13 or not stamp.isdigit() or b"9,0,l,bt," not in output:
            sys.exit("Risposta di batterystats non riconosciuta. Nessun file trasferito.")
        suffix = ".txt"
    else:
        config = Path(__file__).with_name("sonda.pbtxt").read_bytes()
        print("Registro dieci secondi di attività. Usa il telefono come previsto dalla prova.", flush=True)
        output = capture("shell", "-T", "perfetto --txt -c - -o -", data=config)
        if output[:1] != b"\x0a" or len(output) < 32:
            sys.exit("Traccia Perfetto mancante o non valida. Nessun file trasferito.")
        stamp = capture("shell", "date", "+%s%3N").strip()
        suffix = ".pftrace"
    if len(output) > (24 if args.tipo == "report" else 32) * 1024 * 1024:
        sys.exit("Acquisizione troppo grande per l'importazione.")
    if len(stamp) != 13 or not stamp.isdigit():
        sys.exit("L'orologio Android non ha restituito un valore in millisecondi.")

    with tempfile.TemporaryDirectory(prefix="sonda-") as directory:
        name = f"sonda-{args.tipo}-{stamp.decode('ascii')}-{os.urandom(3).hex()}{suffix}"
        source = Path(directory) / name
        source.write_bytes(output)
        capture("push", str(source), "/sdcard/Download/" + name)
    print("In Download sul telefono trovi", name)
    if args.tipo == "report":
        print("Apri Sonda → Fonti → Importa report ADB.")
    else:
        print("Apri Sonda → Fonti → Tracce Perfetto → Importa traccia Perfetto.")
    print("Il file può contenere dati personali. Eliminalo da Download dopo l'importazione.")


if __name__ == "__main__":
    try:
        main()
    except FileNotFoundError:
        sys.exit("Controlla che adb sia nel PATH e che sonda.pbtxt sia vicino allo script.")
    except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
        sys.exit("ADB non ha completato l'operazione. Verifica il collegamento e le autorizzazioni.")
