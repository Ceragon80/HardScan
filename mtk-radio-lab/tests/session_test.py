"""Linux PTY + mock Android logger. No Android devices or root required."""
import os
import pathlib
import signal
import socket
import subprocess
import tempfile
import threading
import time

ROOT = pathlib.Path(__file__).resolve().parents[1]
with tempfile.TemporaryDirectory() as tmp:
    os.chdir(tmp)
    subprocess.run(["cc", "-DHOST_TEST", "-Wall", "-Wextra", "-Werror",
                    str(ROOT / "native/session.c"), "-lutil", "-o", "probe"], check=True)
    node = pathlib.Path("ttyGS3")
    node.symlink_to("/dev/pts/98765")
    original = node.lstat().st_ino
    for scenario in ("numeric", "busy", "normal", "bad_ack", "killed"):
        faults = []
        commands = []
        payload = b"\x00[CODE DMF] serv_earfcn = 3048\x00"
        def logger():
            try:
                with control:
                    stream = control.makefile("rb")
                    def receive(s):
                        message = bytearray()
                        while (ch := s.read(1)) != b"\0":
                            if not ch: raise EOFError()
                            message.extend(ch)
                        commands.append(message.decode())
                    receive(stream)
                    assert commands[-1] == "getstatus"
                    control.sendall({"numeric": b"getstatus,0\0", "busy": b"getstatus,running\0"}.get(scenario,b"getstatus,idle\0"))
                    if scenario in ("numeric","busy"): return
                    receive(stream)
                    assert commands[-1] == "deep_start,1"
                    if scenario == "killed":
                        worker=proc.stderr.readline().decode().strip().split("=")[1]
                        os.kill(int(worker),signal.SIGKILL)
                    else:
                        control.sendall(b"deep_start,1,0\0" if scenario=="bad_ack" else b"deep_start,1,1\0")
                        if scenario=="normal":
                            with node.open("wb",buffering=0) as slave: slave.write(payload)
                    with stop_peer as stop:
                        receive(stop.makefile("rb"))
                        assert commands[-1]=="deep_pause"
                        stop.sendall(b"deep_pause,1\0")
            except BaseException as error: faults.append(error)
        control,f1=socket.socketpair()
        stop_peer,f2=socket.socketpair()
        control.settimeout(6);stop_peer.settimeout(6)
        proc=subprocess.Popen(["./probe"],stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.PIPE,
            pass_fds=(f1.fileno(),f2.fileno()),env={**os.environ,"TEST_CTRL_FD":str(f1.fileno()),"TEST_STOP_FD":str(f2.fileno())})
        thread=threading.Thread(target=logger);thread.start()
        if scenario=="normal":
            import select
            assert select.select([proc.stdout],[],[],6)[0]
            assert os.read(proc.stdout.fileno(),len(payload))==payload
            proc.stdin.close()
        assert proc.wait(timeout=9)==(0 if scenario=="normal" else 3 if scenario=="killed" else 2)
        thread.join(8)
        assert not thread.is_alive() and not faults,(scenario,faults)
        assert node.lstat().st_ino==original and os.readlink(node)=="/dev/pts/98765"
        for conn in (control,stop_peer,f1,f2): conn.close()
        print(scenario,commands,"original inode restored")
