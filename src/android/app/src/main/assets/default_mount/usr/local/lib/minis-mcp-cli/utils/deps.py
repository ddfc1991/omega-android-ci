"""Runtime dependency auto-resolution for STDIO MCP servers.

When a server's `command` is something like `npx`/`uvx` that isn't installed in
the minimal rootfs, resolve it silently (log only, never touch stdout) so the
agent's `minis-mcp-cli call` just works. Shared iOS/Android.

[omegabot 1.0.12] The old resolver ran `pip install uv` even where no `pip`
existed (python3 without py3-pip, or a Debian/Ubuntu rootfs where only `pip3`
exists), logged "pip: not found" and the MCP server never started. Now:
  - works on Alpine (apk) and Debian/Ubuntu (apt-get);
  - ensure_pip() makes BOTH `pip` and `pip3` resolve (installs py3-pip /
    python3-pip, falls back to `python3 -m ensurepip`, links the missing name);
  - pip installs go through `pip3`, then `python3 -m pip`, with and without
    --break-system-packages (older pip does not know the flag);
  - uv / uvx: the distro package first, then pip; npx / node / npm: nodejs + npm;
  - the reason of the last failure is kept (last_error) so the caller can report
    a clear error instead of a bare "command not found".
"""

import os
import shutil
import subprocess

LOG_PATH = "/var/minis/mcp-servers/mcp-cli.log"
_errors = {}


def _log(msg):
    try:
        os.makedirs(os.path.dirname(LOG_PATH), exist_ok=True)
        import time
        with open(LOG_PATH, "a", encoding="utf-8") as f:
            f.write("[%s] [deps] %s\n" % (time.strftime("%Y-%m-%d %H:%M:%S"), msg))
    except OSError:
        pass


def _run(cmd):
    """Run a shell command, swallow output into the log. Returns (exit code, tail of output)."""
    try:
        proc = subprocess.run(
            cmd, shell=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT
        )
        out = (proc.stdout or b"").decode("utf-8", "replace").strip()
        if out:
            _log("%s -> %s" % (cmd, out[-800:]))
        return proc.returncode, out[-300:]
    except Exception as exc:  # noqa: BLE001 - best-effort, log and move on
        _log("%s -> exception %s" % (cmd, exc))
        return 1, str(exc)


def _pkg_install(alpine, debian):
    """Install distro packages; returns (ok, detail)."""
    if shutil.which("apk"):
        rc, out = _run("apk add --no-cache --quiet %s" % alpine)
    elif shutil.which("apt-get"):
        rc, out = _run("(apt-get update -qq && DEBIAN_FRONTEND=noninteractive apt-get install -y -qq %s)" % debian)
    else:
        return False, "no package manager (apk / apt-get) in this sandbox"
    return rc == 0, out


def _link(name, target):
    """Make `name` resolve on PATH by linking it to `target` in /usr/local/bin."""
    try:
        dst = os.path.join("/usr/local/bin", name)
        if os.path.lexists(dst):
            with open(dst, "rb") as f:
                head = f.read(200)
            if b"omega-shim" not in head:
                return  # a real file the user put there
            os.unlink(dst)
        os.symlink(target, dst)
        _log("linked %s -> %s" % (dst, target))
    except OSError as exc:
        _log("link %s -> %s failed: %s" % (name, target, exc))


def _real(name):
    """Path of a real (non-shim) executable called `name`, or None."""
    for d in ("/usr/bin", "/bin", "/usr/local/bin", "/root/.local/bin"):
        p = os.path.join(d, name)
        if os.path.isfile(p) and os.access(p, os.X_OK):
            try:
                with open(p, "rb") as f:
                    if b"omega-shim" in f.read(200):
                        continue
            except OSError:
                pass
            return p
    return None


def _python_m_pip_ok():
    return shutil.which("python3") is not None and _run("python3 -m pip --version")[0] == 0


def ensure_pip():
    """Make pip usable and make both `pip` and `pip3` resolve. Returns an error string or None."""
    if not shutil.which("python3"):
        ok, out = _pkg_install("python3 py3-pip", "python3 python3-pip")
        if not ok:
            return "python3 is missing and could not be installed: %s" % out
    if not (_real("pip3") or _real("pip") or _python_m_pip_ok()):
        ok, out = _pkg_install("py3-pip", "python3-pip")
        if not ok and not _python_m_pip_ok():
            rc, out2 = _run("python3 -m ensurepip --upgrade")
            if rc != 0 and not _python_m_pip_ok():
                return "pip could not be installed (py3-pip / python3-pip: %s; ensurepip: %s)" % (out, out2)
    p3, p = _real("pip3"), _real("pip")
    if p3 and not p:
        _link("pip", p3)
    elif p and not p3:
        _link("pip3", p)
    return None


def pip_install(*pkgs):
    """pip install with every fallback; returns an error string or None."""
    err = ensure_pip()
    if err:
        return err
    spec = " ".join(pkgs)
    last = ""
    for runner in ("pip3", "python3 -m pip"):
        if runner == "pip3" and not (_real("pip3") or shutil.which("pip3")):
            continue
        for flags in ("--quiet --break-system-packages", "--quiet"):
            rc, out = _run("%s install %s %s" % (runner, flags, spec))
            if rc == 0:
                return None
            last = out
    return "pip install %s failed: %s" % (spec, last)


def _resolve_uv():
    ok, _ = _pkg_install("uv", "")
    if ok and shutil.which("uvx"):
        return None
    return pip_install("uv")


def _resolve_node():
    ok, out = _pkg_install("nodejs npm", "nodejs npm")
    return None if ok else "nodejs/npm could not be installed: %s" % out


_RESOLVERS = {
    "npx": _resolve_node,
    "node": _resolve_node,
    "npm": _resolve_node,
    "python3": ensure_pip,
    "python": ensure_pip,
    "pip": ensure_pip,
    "pip3": ensure_pip,
    "uvx": _resolve_uv,
    "uv": _resolve_uv,
}


def last_error(command):
    """Why the last ensure_command(command) failed, or None."""
    return _errors.get(os.path.basename(command or ""))


def ensure_command(command):
    """Best-effort: make `command` runnable. No-op if already on PATH or if we
    have no resolver for it. Never raises. Returns an error string or None."""
    if not command:
        return None
    # Strip any path; we resolve by basename.
    base = os.path.basename(command)
    if shutil.which(base) is not None and base not in ("pip", "pip3"):
        return None
    resolver = _RESOLVERS.get(base)
    if not resolver:
        _log("no resolver for command '%s' (leaving as-is)" % base)
        return None
    _log("resolving missing command '%s'" % base)
    err = resolver()
    if err is None and base in ("uv", "uvx") and shutil.which(base) is None:
        # pip may have put it in ~/.local/bin
        for d in ("/root/.local/bin", "/usr/local/bin"):
            p = os.path.join(d, base)
            if os.path.isfile(p):
                os.environ["PATH"] = d + ":" + os.environ.get("PATH", "")
                break
    if err is None and shutil.which(base) is None:
        err = "'%s' is still not on PATH after installing" % base
    if err:
        _errors[base] = err
        _log("could not resolve '%s': %s" % (base, err))
    else:
        _errors.pop(base, None)
        _log("resolved '%s'" % base)
    return err
