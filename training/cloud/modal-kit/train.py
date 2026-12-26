# Runs a bundle script (default finetune.sh) on a Modal GPU container. The container works on its local disk and
# mirrors the runs (without rows/ and work/), evaluations and logs into the volume prism-runs under JOB every minute,
# and restores them from there on start, so a preempted or repeated call resumes like drive.sh's RESUME. HOURS after
# the call began (a preemption retry keeps the call's deadline) it writes STOP, so finetune.sh ends at its newest
# version; Modal kills each attempt 15 minutes after that whatever happens. Each minute's status line (CPU load, java
# memory, GPU use, newest finetune.out line) goes to the app log and to JOB/status.log.
#   modal run --detach train.py --job scratch-S --gpu L40S:2 --cores 32 --hours 3 --env "ARMS=S TABLES= ITERATIONS=30"
#   modal volume get prism-runs scratch-S/status.log -      modal app logs prism-jpml      modal app stop prism-jpml
import shlex
import subprocess
import time
from pathlib import Path

import modal

CLOUD = Path(__file__).resolve().parent.parent
DJL_CACHE = "/root/.djl.ai/pytorch/2.11.0-cu128-linux-x86_64"
UNLOADABLE_LIBS = ("libtorch_python.so libnnapi_backend.so libbackend_with_compiler.so libjitbackend_test.so "
                   "libtorchbind_test.so libaoti_custom_ops.so libcufile_rdma* libc10d_cuda_test.so *.a")

image = (
    modal.Image.from_registry("nvidia/cuda:12.8.1-runtime-ubuntu22.04", add_python="3.12")
    .apt_install("openjdk-21-jdk-headless", "rsync", "procps")
    .add_local_dir(CLOUD / "bundle", "/root/kit", copy=True, ignore=["djl", "kernel", "*.log", "*.out", "runs"])
    .add_local_file(CLOUD / "native-linux.tgz", "/root/native-linux.tgz", copy=True)
    .run_commands(
        "cd /root/kit && sed -i 's/\\r$//' *.sh && mkdir /root/stage && tar xzf /root/native-linux.tgz -C /root/stage"
        " && mv prism4p-jpml.jar prism4p-linux.jar && jar uf prism4p-linux.jar -C /root/stage jnilib -C /root/stage native"
        " && rm -rf /root/stage /root/native-linux.tgz && ln -s /root/kit /root/work")
    # One 32-game iteration: bakes DJL's libtorch download into the image and fails the build when training fails.
    .run_commands(f"cd /root/work && bash bench.sh warm 32 32 | tee /dev/stderr | grep -q 'Command finished: prism train OK'"
                  f" && rm -rf runs warm.* && cd {DJL_CACHE} && rm -f {UNLOADABLE_LIBS}", gpu="L4")
)
app = modal.App("prism-jpml", image=image)
volume = modal.Volume.from_name("prism-runs", create_if_missing=True)
WORK, VOL = Path("/root/work"), Path("/vol")


def sh(command: str) -> str:
    return subprocess.run(command, shell=True, capture_output=True, text=True).stdout.strip()


def mirror(source: Path, target: Path):
    target.mkdir(parents=True, exist_ok=True)
    sh(f"cd {source} && rsync -a --exclude='/runs/*/rows' --exclude='/runs/*/work' --exclude='*.lock' "
       f"$(ls -d runs evals *.out *.log *.toml 2>/dev/null) {target}/")


@app.function(volumes={VOL: volume}, ephemeral_disk=200 * 1024)
def train(job: str, script: str, env: str, hours: float, vcpus: int, gpus: int):
    saved = VOL / job
    WORK.unlink()
    WORK.mkdir()
    sh(f"ln -s /root/kit/* {WORK}/")
    if saved.exists():
        mirror(saved, WORK)
    saved.mkdir(parents=True, exist_ok=True)
    deadline_file, call = saved / "deadline", modal.current_function_call_id()
    recorded = deadline_file.read_text().split() if deadline_file.exists() else []
    if recorded[:1] != [call]:
        recorded = [call, str(time.time() + hours * 3600)]
        deadline_file.write_text(" ".join(recorded))
    deadline = float(recorded[1])
    process = subprocess.Popen(f"cd {WORK} && env {env} GPUS={gpus} CORES={vcpus} bash {shlex.quote(script)}", shell=True)

    def report_and_mirror():
        load = sh("cut -d' ' -f1-3 /proc/loadavg")
        java_gb = sh("ps -C java -o rss= | awk '{s+=$1} END {printf \"%.1f\", s/1048576}'")
        gpu_use = sh("nvidia-smi --query-gpu=utilization.gpu,memory.used --format=csv,noheader,nounits | paste -sd' '")
        progress = sh(f"tail -1 {WORK}/finetune.out 2>/dev/null")
        line = f"{time.strftime('%H:%M:%S')} load {load}/{vcpus} java {java_gb}GB gpu%,MB [{gpu_use}] | {progress}"
        print(line, flush=True)
        mirror(WORK, saved)
        with (saved / "status.log").open("a") as log:
            log.write(line + "\n")
        volume.commit()

    while process.poll() is None:
        if time.time() > deadline and not (WORK / "STOP").exists():
            (WORK / "STOP").touch()
            print("HOURS reached: wrote STOP", flush=True)
        report_and_mirror()
        time.sleep(60)
    report_and_mirror()
    print(f"{script} exited with {process.returncode}", flush=True)


@app.local_entrypoint()
def main(job: str, gpu: str = "L40S:2", cores: int = 32, hours: float = 1.0, memory_gb: int = 64,
         script: str = "finetune.sh", env: str = "ARMS=S TABLES= ITERATIONS=1"):
    train.with_options(gpu=gpu, cpu=(cores, cores + 0.5), memory=(memory_gb * 1024, memory_gb * 1024 + 8192),
                       timeout=int(hours * 3600) + 900, env={"JAVA_TOOL_OPTIONS": f"-Xmx{memory_gb * 3 // 4}g"},
                       ).remote(job, script, env, hours, cores * 2, int(gpu.partition(":")[2] or 1))
