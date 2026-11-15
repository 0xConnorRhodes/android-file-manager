#!/usr/bin/env python3
"""Minimal SFTP server on 127.0.0.1:2222 serving the fixture user's home dir."""
import os, socket, threading, time, traceback
import paramiko

HOST_KEY_PATH = "/tmp/fm-e2e/sftp_hostkey"
CLIENT_KEY_PATH = "/tmp/fm-e2e/sftpkey"  # client's private key; used to get expected pubkey
LISTEN = ("127.0.0.1", 2222)

def log(*a):
    print(*a, flush=True)

if not os.path.exists(HOST_KEY_PATH):
    os.system(f"ssh-keygen -t ed25519 -N '' -f {HOST_KEY_PATH} -q")

EXPECTED = paramiko.Ed25519Key.from_private_key_file(CLIENT_KEY_PATH)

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
        t.set_subsystem_handler("sftp", paramiko.SFTPServer)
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
