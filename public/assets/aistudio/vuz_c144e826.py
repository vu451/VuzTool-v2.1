#!/usr/bin/env python3
"""Vuz Hub - Terminal Edition. Lệnh khởi chạy duy nhất: python vuz.py"""
import os
import sys

if sys.version_info < (3, 8):
    sys.exit("Vuz Hub cần Python 3.8 trở lên.")

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))


def _setup_io():
    """Ép UTF-8 (gõ/hiện tiếng Việt) và bật readline để sửa dòng khi gõ."""
    for stream in (sys.stdin, sys.stdout, sys.stderr):
        try:
            stream.reconfigure(encoding="utf-8", errors="replace")
        except (AttributeError, ValueError):
            pass
    try:
        import readline  # noqa: F401
    except ImportError:
        pass


def main(argv=None):
    _setup_io()
    argv = list(sys.argv[1:] if argv is None else argv)
    from core import config, ui
    if "--no-color" in argv:
        ui.set_color(False)
        argv.remove("--no-color")
    if "--version" in argv:
        print("%s %s" % (config.APP_NAME, config.VERSION))
        return 0
    if "--help" in argv or "-h" in argv:
        print("Vuz Hub %s\n  python vuz.py              mở giao diện\n  python vuz.py --diag       in báo cáo chẩn đoán\n"
              "  python vuz.py --tools      liệt kê tool\n  python vuz.py --no-color   tắt màu\n  python vuz.py --version" % config.VERSION)
        return 0
    from core.app import App
    app = App()
    if "--diag" in argv:
        print(app.reg.run("diag_report").text)
        return 0
    if "--tools" in argv:
        for t in app.reg.tools():
            print("%-18s %-12s %s" % (t.id, app.reg.state(t), t.name))
        return 0
    try:
        app.main_menu()
    except (KeyboardInterrupt, EOFError):
        print("\nĐã thoát Vuz Hub.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
