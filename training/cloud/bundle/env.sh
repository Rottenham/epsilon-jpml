if [ -x /usr/lib/jvm/java-21-openjdk-amd64/bin/jar ]; then export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64; else export JAVA_HOME=/opt/jdk; fi
export PATH=/usr/local/cuda/bin:$JAVA_HOME/bin:$PATH
export CUDACXX=/usr/local/cuda/bin/nvcc
export PYTORCH_FLAVOR=cu128
export TORCH_CUDA_ARCH_LIST="8.0;8.6;8.9;9.0;12.0"
# Puts pt=X±E (JPML points per game: utility × 30) in front of an evaluation line that reports utility=U±E.
pt() { awk 'match($0, /utility=[-+]?[0-9.]+±[0-9.]+/) { split(substr($0, RSTART + 8, RLENGTH - 8), u, "±"); $0 = sprintf("pt=%+.2f±%.2f %s", 30 * u[1], 30 * u[2], $0) } 1'; }
