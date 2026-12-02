#!/usr/bin/env python3
"""Vuz Hub Backend + Web (bản chạy local).

  python3 vuz_server.py                       chạy máy chủ tại http://127.0.0.1:8787
  python3 vuz_server.py create-superadmin     tạo Super Admin duy nhất (nhập mật khẩu ẩn)
  python3 vuz_server.py backup                sao lưu database
"""
import argparse
import getpass
import os
import sys

ROOT = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, ROOT)


def main(argv=None):
    ap = argparse.ArgumentParser(prog="vuz_server.py", description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("command", nargs="?", default="run", choices=("run", "create-superadmin", "backup"))
    ap.add_argument("--host", default="127.0.0.1", help="mặc định 127.0.0.1 (chỉ máy này)")
    ap.add_argument("--port", type=int, default=8787)
    ap.add_argument("--data-dir", default=os.environ.get("VUZ_SERVER_DATA") or os.path.expanduser("~/.vuzhub-server"))
    ap.add_argument("--username", default="")
    ap.add_argument("--password-stdin", action="store_true", help="đọc mật khẩu từ stdin (tự động hóa)")
    a = ap.parse_args(argv)

    data = os.path.abspath(os.path.expanduser(a.data_dir))
    os.makedirs(data, mode=0o700, exist_ok=True)
    os.environ.setdefault("VUZ_HOME", os.path.join(data, "hub"))   # cấu hình/log của Tool Registry

    from server import api, db as dbm, sec
    state = api.State(data)

    if a.command == "create-superadmin":
        con = state.connect()
        if con.execute("SELECT 1 FROM users WHERE role='super_admin'").fetchone():
            print("Đã có Super Admin. Hệ thống chỉ cho phép duy nhất một Super Admin.")
            return 1
        name = a.username or input("Tên Super Admin: ").strip()
        if not api.USERNAME_RE.match(name) or name.lower() in api.RESERVED:
            print("Tên không hợp lệ (3-32 ký tự chữ/số/_ . và không dùng tên dành riêng).")
            return 1
        if a.password_stdin:
            pw = sys.stdin.readline().rstrip("\n")
        else:
            pw = getpass.getpass("Mật khẩu: ")
            if pw != getpass.getpass("Nhập lại: "):
                print("Hai mật khẩu không khớp.")
                return 1
        pr = sec.password_problem(pw, name)
        if pr:
            print(pr)
            return 1
        try:
            con.execute("INSERT INTO users(username,pw_hash,role,created) VALUES(?,?,?,?)",
                        (name, sec.hash_password(pw), "super_admin", dbm.now()))
        except Exception:
            print("Không tạo được (tên trùng hoặc đã có Super Admin).")
            return 1
        con.execute("INSERT INTO audit(ts,actor,action,target,ip) VALUES(?,?,?,?,?)",
                    (dbm.now(), "cli", "superadmin.create", name, "local"))
        print("Đã tạo Super Admin '%s'. Đăng nhập tại giao diện web." % name)
        return 0

    if a.command == "backup":
        import sqlite3
        import time
        d = os.path.join(data, "backups")
        os.makedirs(d, mode=0o700, exist_ok=True)
        path = os.path.join(d, "vuz-%s.db" % time.strftime("%Y%m%d-%H%M%S"))
        dst = sqlite3.connect(path)
        state.connect().backup(dst)
        dst.close()
        os.chmod(path, 0o600)
        print("Đã sao lưu:", path)
        return 0

    from core.app import App
    state.registry = App().reg
    srv = api.serve(state, a.host, a.port)
    has_super = bool(state.connect().execute("SELECT 1 FROM users WHERE role='super_admin'").fetchone())
    print("Vuz Hub chạy tại http://%s:%d   (dữ liệu: %s)" % (a.host, a.port, data))
    if not has_super:
        print("Chưa có Super Admin. Chạy:  python3 vuz_server.py create-superadmin")
    if a.host not in ("127.0.0.1", "localhost", "::1"):
        print("CẢNH BÁO: đang mở ra mạng bằng HTTP thường. Đặt sau reverse proxy HTTPS trước khi dùng thật.")
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        print("\nĐã dừng.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
