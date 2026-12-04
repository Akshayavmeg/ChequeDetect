#!/bin/sh
R=./scripts/run_hybrid_bench.sh
for img in A B R V; do
  for impl in standard separate hybrid; do $R --impl $impl --img $img --threads 2 -n 20 --warm 5; done
done
for t in 1 4; do for img in A B; do $R --impl hybrid --img $img --threads $t -n 20 --warm 5; done; done
echo '{"DONE":1}' >> results/hybrid/runs.jsonl
