"""Linux PTY + mock Android logger. No Android devices or root required."""
import fcntl
import os
import pathlib
import select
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
    for scenario in ("numeric", "busy", "normal", "bad_ack", "killed", "delayed_output", "stalled_output", "stop_while_waiting", "overflow", "frozen"):
        blocked = scenario in ("delayed_output", "stalled_output", "stop_while_waiting", "overflow", "frozen")
        payload_sent = threading.Event()
        faults = []
        commands = []
        payload = b"\x00[CODE DMF] serv_earfcn = 3048\x00"
        if scenario == "frozen":
            # DSP frames give way beyond a quarter of the backlog, frames of stream 0 stay.
            def dmf(stream, n): return b"\xac\xca\xef\x10" + n.to_bytes(4, "little") + bytes((16, stream)) + bytes(6) + b"\x55" * n
            unit = dmf(0x96, 3000) + dmf(0, 500)
            payload = unit * 40
            group = pathlib.Path("cgroup/uid_1/pid_2"); group.mkdir(parents=True)
            for g in (group, group.parent): (g / "cgroup.freeze").write_text("1\n")
            (group.parent.parent / "cgroup.freeze").write_text("1\n")
            pathlib.Path("proc/4242").mkdir(parents=True)
            pathlib.Path("proc/4242/cgroup").write_text("0::/uid_1/pid_2\n")
            pathlib.Path("proc/4242/stat").write_text("4242 (a) b) S 1 1\n")
        if scenario == "overflow": payload = bytes(range(256)) * 800  # 200 KiB for a backlog of 64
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
                        if scenario == "normal" or blocked:
                            with node.open("wb", buffering=0) as slave:
                                rest = memoryview(payload)
                                while rest: rest = rest[slave.write(rest):]
                            payload_sent.set()
                    with stop_peer as stop:
                        receive(stop.makefile("rb"))
                        assert commands[-1]=="deep_pause"
                        stop.sendall(b"deep_pause,1\0")
            except BaseException as error: faults.append(error)
        control,f1=socket.socketpair()
        stop_peer,f2=socket.socketpair()
        control.settimeout(11);stop_peer.settimeout(11)
        if blocked:
            pipe_read, pipe_write = os.pipe()
            pipe_size = fcntl.fcntl(pipe_write, fcntl.F_GETPIPE_SZ)
            assert os.write(pipe_write, b"X" * pipe_size) == pipe_size
        proc=subprocess.Popen(["./probe","0"]+(["-","4242"] if scenario=="frozen" else []),stdin=subprocess.PIPE,
            stdout=pipe_write if blocked else subprocess.PIPE,stderr=subprocess.PIPE,
            pass_fds=(f1.fileno(),f2.fileno()),env={**os.environ,"TEST_CTRL_FD":str(f1.fileno()),"TEST_STOP_FD":str(f2.fileno())})
        if blocked:
            os.close(pipe_write)
        thread=threading.Thread(target=logger);thread.start()
        if blocked:
            assert payload_sent.wait(3)
        if scenario == "delayed_output":
            time.sleep(0.8)
            remaining = pipe_size
            while remaining:
                assert select.select([pipe_read], [], [], 3)[0]
                remaining -= len(os.read(pipe_read, remaining))
            assert select.select([pipe_read], [], [], 3)[0]
            assert os.read(pipe_read, len(payload)) == payload
            proc.stdin.close()
        if scenario == "frozen":
            time.sleep(1.2)
            assert (group / "cgroup.freeze").read_text()[0] == "0" and (group.parent / "cgroup.freeze").read_text()[0] == "0"
            assert (group.parent.parent / "cgroup.freeze").read_text()[0] == "1", "the root group is not ours"
            got = b""
            while select.select([pipe_read], [], [], 0.5)[0]: got += os.read(pipe_read, 65536)
            got = got[pipe_size:]
            assert got.count(dmf(0, 500)) == 40, "every message is kept"
            assert 3 <= got.count(dmf(0x96, 3000)) < 40 and len(got) == 40 * 516 + 3016 * got.count(dmf(0x96, 3000)), "whole frames only"
            proc.stdin.close()
        if scenario == "overflow":
            # The logger was never held up (payload_sent); the start of the data is whole, the rest is counted as lost.
            time.sleep(0.8)
            got = b""
            while select.select([pipe_read], [], [], 0.5)[0]: got += os.read(pipe_read, 65536)
            got = got[pipe_size:]
            assert len(got) >= 56000 and payload.startswith(got[:56000]), len(got)
            proc.stdin.close()
        if scenario == "stop_while_waiting":
            proc.stdin.close()
        if scenario=="normal":
            assert select.select([proc.stdout],[],[],6)[0]
            assert os.read(proc.stdout.fileno(),len(payload))==payload
            proc.stdin.close()
        expected = {"normal": 0, "delayed_output": 0, "overflow": 0, "frozen": 0, "killed": 3, "stalled_output": 4}
        rc = proc.wait(timeout=14); assert rc == expected.get(scenario, 2), (scenario, rc, faults)
        diagnostics = proc.stderr.read().decode()
        if scenario == "delayed_output":
            assert "output_stalls=1" in diagnostics and "capture_end=app_stop" in diagnostics
        if scenario == "stalled_output":
            assert "capture_end=output_timeout" in diagnostics and "output_stalls=1" in diagnostics
        if scenario == "stop_while_waiting":
            assert "capture_end=app_stop" in diagnostics
        if scenario == "frozen":
            assert "state=S freeze=11 thawed=1" in diagnostics and "app_thaws=1" in diagnostics, diagnostics
        if scenario == "overflow":
            lost = int(diagnostics.split("lost_bytes=")[1].split()[0])
            assert "capture_end=app_stop" in diagnostics and len(got) + lost == len(payload), (len(got), diagnostics)
        if blocked:
            os.close(pipe_read)
        thread.join(13)
        assert not thread.is_alive() and not faults,(scenario,faults)
        assert node.lstat().st_ino==original and os.readlink(node)=="/dev/pts/98765"
        for conn in (control,stop_peer,f1,f2): conn.close()
        print(scenario,commands,"original inode restored")
