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
    def worker_of(proc):
        """The worker shares stderr and on a loaded machine may write its own line first."""
        for line in proc.stderr:
            if line.startswith(b"worker="): return int(line[7:])
        raise AssertionError("no worker")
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
                        worker=worker_of(proc)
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

    # The request for EM messages: asked on the AT socket, taken back at the end and when the worker is killed.
    for scenario in ("asked", "refused", "killed", "absent"):
        pathlib.Path("atci").unlink(missing_ok=True)
        server = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM); said = []; faults = []
        if scenario != "absent": server.bind("atci"); server.listen(2)
        def modem():
            try:
                conn, _ = server.accept(); conn.settimeout(10); data = b""
                while True:
                    part = conn.recv(256)
                    if not part: return
                    data += part
                    while b"\r" in data:
                        line, data = data.split(b"\r", 1); line = line.decode(); said.append(line)
                        if line == "AT+EINFO?": conn.sendall(b"AT+EINFO?\r\r\n+EINFO: 2\r\n\r\nOK\r\n")
                        elif scenario == "refused" and ",178," in line: conn.sendall(b"\r\nERROR\r\n")
                        else:
                            conn.sendall(b"\r\nO"); time.sleep(0.02); conn.sendall(b"K\r\n")
                            if line == "AT+EINFO=10,178,0": conn.sendall(b"+ENWINFO: 178,01\r\n+ENWINFO: 178,02\r\n")
            except BaseException as error: faults.append(error)
        if scenario != "absent": at = threading.Thread(target=modem); at.start()
        control, f1 = socket.socketpair(); stop_peer, f2 = socket.socketpair()
        control.settimeout(11); stop_peer.settimeout(11)
        proc = subprocess.Popen(["./probe", "0", "-", "0", "174,178,+75"], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
            pass_fds=(f1.fileno(), f2.fileno()), env={**os.environ, "TEST_CTRL_FD": str(f1.fileno()), "TEST_STOP_FD": str(f2.fileno())})
        worker = worker_of(proc)
        assert control.recv(64) == b"getstatus\0"; control.sendall(b"getstatus,idle\0")
        assert control.recv(64) == b"deep_start,1\0"; control.sendall(b"deep_start,1,1\0")
        with node.open("wb", buffering=0) as slave: slave.write(b"data")
        assert select.select([proc.stdout], [], [], 6)[0]
        time.sleep(0.6)
        if scenario != "absent": assert said == ["AT+EINFO?", "AT+EINFO=10,174,0", "AT+EINFO=10,178,0", "AT+EINFO=10,75,0"], said
        if scenario == "killed": os.kill(worker, signal.SIGKILL)
        else: proc.stdin.close()
        assert stop_peer.recv(64) == b"deep_pause\0"; stop_peer.sendall(b"deep_pause,1\0")
        assert proc.wait(timeout=14) == (3 if scenario == "killed" else 0), scenario
        diagnostics = proc.stderr.read().decode()
        if scenario == "absent": assert "em_request_error=socket" in diagnostics, diagnostics
        else:
            at.join(10); assert not at.is_alive() and not faults, faults
            back = ["AT+EINFO=10,174,1"] + ([] if scenario == "refused" else ["AT+EINFO=10,178,1"]) + ["AT+EINFO=2"]
            assert said[4:] == back, (scenario, said)
            assert ("refused=178" if scenario == "refused" else "lines=178:2,") in diagnostics, diagnostics
        assert node.lstat().st_ino == original
        for conn in (control, stop_peer, f1, f2, server): conn.close()
        print("em", scenario, said[-1:])

    # Trial mode: another port; a killed run leaves it to be put back by a run that knows only the usual one.
    other = pathlib.Path("ttyGS1"); other.symlink_to("/dev/pts/98764"); first = other.lstat().st_ino
    for value in ("./ttyGS1 com.mediatek.mdlogger.socket3", "./ttyGS12 com.mediatek.mdlogger.socket3", "/etc/passwd com.mediatek.mdlogger.socket3", "./ttyGS1 other.socket", "./ttyGS1 com.mediatek.mdlogger.x more", "./ttyGS1"):
        good = value.endswith("GS1 com.mediatek.mdlogger.socket3")
        control, f1 = socket.socketpair(); stop_peer, f2 = socket.socketpair(); control.settimeout(10); stop_peer.settimeout(10)
        env = {**os.environ, "TEST_CTRL_FD": str(f1.fileno()), "TEST_STOP_FD": str(f2.fileno()), "RADIOLAB_ANY": value}
        proc = subprocess.Popen(["./probe", "0"], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE, pass_fds=(f1.fileno(), f2.fileno()), env=env)
        if good:
            assert control.recv(64) == b"getstatus\0"; control.sendall(b"getstatus,idle\0")
            assert control.recv(64) == b"deep_start,1\0" and node.lstat().st_ino == original and other.lstat().st_ino != first
            control.sendall(b"deep_start,1,1\0"); os.kill(proc.pid, signal.SIGKILL); os.kill(worker_of(proc), signal.SIGKILL); proc.wait(5)
            assert other.lstat().st_ino != first
            env.pop("RADIOLAB_ANY"); time.sleep(0.3)
            c2, g1 = socket.socketpair(); s2, g2 = socket.socketpair(); c2.sendall(b"getstatus,running\0")
            again = subprocess.run(["./probe", "0"], stdin=subprocess.PIPE, capture_output=True, timeout=15, pass_fds=(g1.fileno(), g2.fileno()), env={**env, "TEST_CTRL_FD": str(g1.fileno()), "TEST_STOP_FD": str(g2.fileno())})
            assert b"original_link_verified" in again.stderr, again.stderr
        else:
            out, err = proc.communicate(timeout=10); assert proc.returncode == 2 and b"bad_any_modem" in err, (value, err)
        assert other.lstat().st_ino == first and node.lstat().st_ino == original, value
    print("trial mode")

    # AT mode: the asked SIM, its check, answers in pieces, a refusal, silence.
    for scenario in ("ask", "other_sim", "silent"):
        pathlib.Path("atci").unlink(missing_ok=True); pathlib.Path("atci.sim").unlink(missing_ok=True)
        server = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM); server.bind("atci"); server.listen(1); said = []; faults = []
        def modem():
            try:
                conn, _ = server.accept(); conn.settimeout(20); data = b""; slots.append(pathlib.Path("atci.sim").read_text())
                while part := conn.recv(256):
                    data += part
                    while b"\r" in data:
                        line, data = data.split(b"\r", 1); line = line.decode(); said.append(line)
                        if line == "AT+CIMI":
                            if scenario == "silent": continue
                            conn.sendall(b"AT+CIMI\r\r\n001010000000001\r\n\r\nOK\r\n")
                        elif line == "AT+ERAT?": conn.sendall(b"\r\n+ERAT: 7,0,2"); time.sleep(0.05); conn.sendall(b"2,128\r\n\r\nO"); time.sleep(0.05); conn.sendall(b"K")
                        elif line == "AT+ECASW?": conn.sendall(b"\r\n+CME ERROR: 100\r\n")
                        else: conn.sendall(b"\r\nOK\r\n")
            except BaseException as error: faults.append(error)
        slots = []; at = threading.Thread(target=modem); at.start()
        out = subprocess.run(["./probe", "at", "1", "00102" if scenario == "other_sim" else "00101", "AT+ERAT?", "AT+ECASW?", 'AT+X="0A"'],
            capture_output=True, text=True, timeout=15)
        at.join(5); assert not at.is_alive() and not faults, faults
        assert slots == ["1"] and pathlib.Path("atci.sim").read_text() == "0", slots
        assert "00101000" not in out.stdout + out.stderr
        if scenario == "ask":
            assert out.returncode == 0 and out.stdout == "> AT+ERAT?\n+ERAT: 7,0,22,128\n= OK\n> AT+ECASW?\n+CME ERROR: 100\n= ERROR\n> AT+X=\"0A\"\n= OK\n", out.stdout
        else: assert said == ["AT+CIMI"] and "error=" + ("other_sim" if scenario == "other_sim" else "no_answer") in out.stdout, (said, out.stdout)
        server.close(); print("at", scenario)

    # "free": the port held by another program. The test is the logger: its pid is the peer of the socket.
    import shutil
    shutil.rmtree("proc", ignore_errors=True)
    me = pathlib.Path("proc") / str(os.getpid()); (me / "fd").mkdir(parents=True); (me / "comm").write_text("emdlogger\n")
    master, slave = os.openpty(); held = me / "fd" / "7"
    for scenario in ("idle", "paused", "restarted", "stubborn", "old_helper"):
        held.unlink(missing_ok=True); node.unlink()
        node.symlink_to(os.ttyname(slave) if scenario in ("paused", "restarted", "stubborn") else "/dev/pts/98765"); own = node.lstat().st_ino
        if scenario in ("paused", "restarted", "stubborn"): held.symlink_to(os.ttyname(slave))
        ended = []; faults = []
        def end(*_):
            ended.append(1)
            if scenario == "restarted": held.unlink()
        signal.signal(signal.SIGUSR1, end)
        control, f1 = socket.socketpair(); stop_peer, f2 = socket.socketpair()
        def logger():
            try:
                while part := control.recv(64):
                    assert part == b"getstatus\0", part; control.sendall(b"getstatus,1\0")
            except BaseException as error: faults.append(error)
        def pause():
            try:
                if stop_peer.recv(64) == b"deep_pause\0":
                    if scenario == "paused": held.unlink()
                    stop_peer.sendall(b"deep_pause,1\0")
            except BaseException as error: faults.append(error)
        threads = [threading.Thread(target=t) for t in (logger, pause)]
        for t in threads: t.start()
        old = None
        if scenario == "old_helper":
            old = subprocess.Popen(["python3", "-c", "import fcntl,os,time;d=os.open('radio-work',os.O_RDONLY);fcntl.flock(d,fcntl.LOCK_EX);print(1,flush=True);time.sleep(60)"], stdout=subprocess.PIPE)
            old.stdout.readline(); p = pathlib.Path("proc") / str(old.pid); p.mkdir()
            (p / "exe").symlink_to("/data/app/x/lib/arm64/libmtkcapture.so (deleted)"); (p / "cmdline").write_bytes(b"helper\x000\x00-\x00")
        out = subprocess.run(["./probe", "free"], capture_output=True, text=True, timeout=40, pass_fds=(f1.fileno(), f2.fileno()),
            env={**os.environ, "TEST_CTRL_FD": str(f1.fileno()), "TEST_STOP_FD": str(f2.fileno())})
        for conn in (f1, f2): conn.close()
        for t in threads: t.join(5)
        assert not faults, faults
        want = {"idle": "free=paused", "paused": "free=paused", "restarted": "free=restarted", "stubborn": "free=failed", "old_helper": "free=paused"}[scenario]
        assert want in out.stderr, (scenario, out.stderr)
        assert len(ended) == (1 if scenario in ("restarted", "stubborn") else 0), scenario
        assert node.lstat().st_ino == own, "the port itself is not touched"
        if old: assert old.wait(3) == -signal.SIGTERM and "free_old_helpers=1" in out.stderr, out.stderr
        for conn in (control, stop_peer): conn.close()
        print("free", scenario)

