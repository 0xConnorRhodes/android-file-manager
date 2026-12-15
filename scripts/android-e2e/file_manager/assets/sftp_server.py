#!/usr/bin/env python3
"""Minimal SFTP server on 127.0.0.1:2222 serving a synthetic home dir."""
import os, socket, threading, time, traceback
import paramiko

HOST_KEY_PATH = "/tmp/fm-e2e/sftp_hostkey"
CLIENT_KEY_PATH = "/tmp/fm-e2e/sftpkey"  # client's private key; used to get expected pubkey
LISTEN = ("127.0.0.1", 2222)

# The served tree is fully synthetic and lives under SANDBOX: "/" resolves
# there, home is SANDBOX/home/demo, and nothing on the host is reachable.
# The path is deliberately short so the app's breadcrumb bar fits every
# crumb on screen (the e2e asserts the connection-name crumb is visible).
SANDBOX = "/tmp/fme2e"
HOME_DIR = SANDBOX + "/home/demo"


def make_fixture():
    """Create the sandbox tree deterministically (idempotent)."""
    for d in [
        SANDBOX + "/etc", SANDBOX + "/usr", SANDBOX + "/var", SANDBOX + "/tmp",
        SANDBOX + "/home/demo/projects", SANDBOX + "/home/demo/Music",
        SANDBOX + "/home/demo/Documents", SANDBOX + "/home/guest",
    ]:
        os.makedirs(d, exist_ok=True)
    for f in [
        SANDBOX + "/etc/hostname", SANDBOX + "/etc/os-release",
        HOME_DIR + "/projects/q4-report.txt", HOME_DIR + "/notes.txt",
    ]:
        if not os.path.exists(f):
            with open(f, "w") as fh:
                fh.write("fixture\n")

def log(*a):
    print(*a, flush=True)

if not os.path.exists(HOST_KEY_PATH):
    os.system(f"ssh-keygen -t ed25519 -N '' -f {HOST_KEY_PATH} -q")

EXPECTED = paramiko.Ed25519Key.from_private_key_file(CLIENT_KEY_PATH)

make_fixture()


def _flags_to_mode(flags):
    if flags & os.O_WRONLY:
        return "wb"
    if flags & os.O_RDWR:
        return "rb+"
    return "rb"


class ServingSFTPHandle(paramiko.SFTPHandle):
    """One open file: real os-level read/write so transfers actually move."""

    def __init__(self, path, flags):
        super().__init__(flags)
        self.path = path
        try:
            self.f = open(path, _flags_to_mode(flags))
        except OSError as e:
            self.f = None
            self.err = e

    def stat(self):
        if self.f is None:
            return paramiko.SFTP_NO_SUCH_FILE
        try:
            return paramiko.SFTPAttributes.from_stat(os.fstat(self.f.fileno()))
        except OSError:
            return paramiko.SFTP_NO_SUCH_FILE

    def read(self, offset, length):
        if self.f is None:
            return paramiko.SFTP_FAILURE
        self.f.seek(offset)
        return self.f.read(length)

    def write(self, offset, data):
        if self.f is None:
            return paramiko.SFTP_FAILURE
        self.f.seek(offset)
        self.f.write(data)
        return paramiko.SFTP_OK

    def close(self):
        if self.f is not None:
            self.f.close()
            self.f = None
        return paramiko.SFTP_OK


class ServingSFTPInterface(paramiko.SFTPServerInterface):
    """Serves a real directory. The default SFTPServerInterface answers
    OP_UNSUPPORTED to everything, which made every SFTP listing (and so
    scenarios 01/02's remote legs) fail right after a successful auth.

    Path model: RELATIVE paths land in the home dir; absolute paths resolve
    inside SANDBOX (normpath'd). This mirrors a plain OpenSSH SFTP server
    from the app's point of view: the user's home is the start folder, but
    "/" is the server root, so the app's up-navigation above home
    (07-sftp-root-up) has real parents to walk and a root listing to render.
    Everything stays inside the sandbox; nothing on the host is reachable.

    REALPATH dispatch: paramiko 5.x calls canonicalize(); older versions
    called realpath(). Both resolve the same way. Realpath is what sshj's
    SFTPClient.realpath(".") uses to canonicalize the app's home folder.
    """

    ROOT = HOME_DIR

    def _resolve(self, path):
        p = path or "/"
        if p.startswith("/"):
            norm = os.path.normpath(p)
            # Server-issued absolute paths (the app canonicalizes home once,
            # then navigates with those paths) are already inside the
            # sandbox; anything else maps inside it.
            if norm == SANDBOX or norm.startswith(SANDBOX + "/"):
                return norm
            return os.path.join(SANDBOX, norm.lstrip("/"))
        if p in ("", "."):
            return self.ROOT
        return os.path.join(self.ROOT, p)

    # paramiko 5.x name; older versions used realpath().
    def canonicalize(self, path):
        return self._resolve(path)

    def realpath(self, path):
        return self._resolve(path)

    def _realpath(self, path):
        return self._resolve(path)

    def list_folder(self, path):
        path = self._realpath(path)
        try:
            names = os.listdir(path)
        except OSError:
            return paramiko.SFTP_NO_SUCH_FILE
        out = []
        for name in names:
            try:
                st = os.stat(os.path.join(path, name))
                out.append(paramiko.SFTPAttributes.from_stat(st, name))
            except OSError:
                pass
        return out

    def stat(self, path):
        try:
            return paramiko.SFTPAttributes.from_stat(os.stat(self._realpath(path)))
        except OSError:
            return paramiko.SFTP_NO_SUCH_FILE

    def lstat(self, path):
        try:
            return paramiko.SFTPAttributes.from_stat(os.lstat(self._realpath(path)))
        except OSError:
            return paramiko.SFTP_NO_SUCH_FILE

    def open(self, path, flags, attr):
        return ServingSFTPHandle(self._realpath(path), flags)

    def remove(self, path):
        try:
            os.remove(self._realpath(path))
            return paramiko.SFTP_OK
        except OSError:
            return paramiko.SFTP_FAILURE

    def rename(self, oldpath, newpath):
        try:
            os.rename(self._realpath(oldpath), self._realpath(newpath))
            return paramiko.SFTP_OK
        except OSError:
            return paramiko.SFTP_FAILURE

    def mkdir(self, path, attr):
        try:
            os.mkdir(self._realpath(path))
            return paramiko.SFTP_OK
        except OSError:
            return paramiko.SFTP_FAILURE

    def rmdir(self, path):
        try:
            os.rmdir(self._realpath(path))
            return paramiko.SFTP_OK
        except OSError:
            return paramiko.SFTP_FAILURE


class Server(paramiko.ServerInterface):
    def check_channel_request(self, kind, chanid):
        return paramiko.OPEN_SUCCEEDED

    def check_auth_publickey(self, username, key):
        log("AUTH PUBKEY user=", username, "type=", key.get_name(),
            "fp=", key.get_fingerprint().hex())
        if username == "demo" and key.get_name() == EXPECTED.get_name() \
           and key.get_fingerprint() == EXPECTED.get_fingerprint():
            log("AUTH OK")
            return paramiko.AUTH_SUCCESSFUL
        log("AUTH FAIL")
        return paramiko.AUTH_FAILED

    def get_allowed_auths(self, username):
        return "password,publickey"

    def check_auth_password(self, username, password):
        # Part 2 of 01-basics walks the wizard with demo/testpass; part 3
        # uses pubkey. Without this branch the password leg could never pass.
        if username == "demo" and password == "testpass":
            log("AUTH OK (password)")
            return paramiko.AUTH_SUCCESSFUL
        log("AUTH FAIL (password)")
        return paramiko.AUTH_FAILED

    def check_channel_shell_request(self, channel):
        return False

    def check_channel_pty_request(self, *a):
        return False

def handle(conn, addr):
    log("CONN from", addr)
    try:
        t = paramiko.Transport(conn)
        t.add_server_key(paramiko.Ed25519Key.from_private_key_file(HOST_KEY_PATH))
        t.set_subsystem_handler("sftp", paramiko.SFTPServer, ServingSFTPInterface)
        try:
            t.start_server(server=Server())
        except paramiko.SSHException as e:
            log("HANDSHAKE FAIL:", repr(e))
            return
        chan = t.accept(30)
        if chan is None:
            log("no channel")
            return
        while t.active:  # bool property in modern paramiko (active() crashed
            time.sleep(1)
    except Exception:
        traceback.print_exc()
    finally:
        try: conn.close()
        except Exception: pass
        log("CLOSED", addr)

def main():
    s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    s.bind(LISTEN)
    s.listen(5)
    log("listening on", LISTEN)
    while True:
        conn, addr = s.accept()
        threading.Thread(target=handle, args=(conn, addr), daemon=True).start()

if __name__ == "__main__":
    main()
