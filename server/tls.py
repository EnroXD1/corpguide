import argparse
from ipaddress import ip_address
from pathlib import Path
import re
import shutil
import subprocess

parser = argparse.ArgumentParser(description="Выпуск сертификата учебного HTTPS-стенда")
parser.add_argument("names", nargs="*", help="IP-адреса или DNS-имена стенда")
parser.add_argument("--dir", type=Path, default=Path(".demo/tls"))
args = parser.parse_args()
openssl = shutil.which("openssl") or Path("C:/Program Files/Git/usr/bin/openssl.exe")
if not Path(openssl).is_file():
    parser.error("Нужен OpenSSL. В Windows подходит OpenSSL из Git for Windows.")


def run(*values):
    subprocess.run([str(openssl), *values], cwd=args.dir, check=True, capture_output=True)


def san(name):
    try:
        return f"IP:{ip_address(name)}"
    except ValueError:
        if not re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9.-]{0,252}", name):
            parser.error(f"Недопустимый IP-адрес или DNS-имя: {name}")
        return f"DNS:{name}"


if __name__ == "__main__":
    names = ",".join(san(name) for name in dict.fromkeys(["localhost", "127.0.0.1", "10.0.2.2", *args.names]))
    args.dir.mkdir(parents=True, exist_ok=True)
    if not (args.dir / "CorpGuide-CA.crt").exists():
        run("req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "3650",
            "-subj", "/CN=CorpGuide Demo CA", "-keyout", "ca.key", "-out", "CorpGuide-CA.crt",
            "-addext", "basicConstraints=critical,CA:TRUE,pathlen:0",
            "-addext", "keyUsage=critical,keyCertSign,cRLSign")
    (args.dir / "extensions.cnf").write_text(
        f"basicConstraints=CA:FALSE\nkeyUsage=critical,digitalSignature,keyEncipherment\n"
        f"extendedKeyUsage=serverAuth\nsubjectAltName={names}\n", encoding="ascii"
    )
    run("req", "-new", "-newkey", "rsa:2048", "-nodes", "-subj", "/CN=CorpGuide Demo",
        "-keyout", "server.key", "-out", "server.csr")
    run("x509", "-req", "-in", "server.csr", "-CA", "CorpGuide-CA.crt", "-CAkey", "ca.key",
        "-CAcreateserial", "-out", "server.crt", "-days", "365", "-sha256", "-extfile", "extensions.cnf")
    print(f"Сертификат для Android: {args.dir.resolve() / 'CorpGuide-CA.crt'}")
