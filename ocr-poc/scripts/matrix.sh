#!/bin/sh
# Full benchmark matrix. Sequential on purpose (parallel runs would contaminate timings).
R=./scripts/run_bench.sh
N="-n 20 --warm 5"
$R onednn_on_pipeline --mode pipeline --det_mk 1 -n 3 --warm 1
for t in 0 1 2 4 6 8 12; do $R "pipe_mk0_t$t" --mode pipeline --threads $t $N; done
for t in 0 4 8; do
  $R "stages_det0_rec0_t$t" --mode stages --threads $t $N
  $R "stages_det0_rec1_t$t" --mode stages --rec_mk 1 --threads $t $N
done
$R stages_det0_rec0_t1 --mode stages --threads 1 $N
$R "pipe_B_default" --mode pipeline --img B -n 10 --warm 3
$R "pipe_B_t4" --mode pipeline --img B --threads 4 -n 10 --warm 3
$R "pipe_B_max960" --mode pipeline --img B --limit_type max --limit_len 960 -n 10 --warm 3
$R "pipe_A_max640" --mode pipeline --limit_type max --limit_len 640 $N
export DOCKER_EXTRA="--cpus 2"
$R "cpus2_default" --mode pipeline $N
$R "cpus2_t2" --mode pipeline --threads 2 $N
export DOCKER_EXTRA="--cpus 4"
$R "cpus4_default" --mode pipeline $N
$R "cpus4_t4" --mode pipeline --threads 4 $N
echo MATRIX_DONE >> results/results.jsonl
