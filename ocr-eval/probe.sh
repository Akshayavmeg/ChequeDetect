echo "flags: $(grep -m1 flags /proc/cpuinfo | tr ' ' '\n' | grep -E '^(sse4_2|avx|avx2|avx512f|fma|avx_vnni)$' | sort -u | tr '\n' ' ')"
python --version; free -m | sed -n 1,2p; df -h / | tail -1; uname -m
