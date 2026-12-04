#!/bin/sh
R=./scripts/run_bench.sh; N="-n 20 --warm 5"
$R "stages_det0_rec1_t1" --mode stages --rec_mk 1 --threads 1 $N
$R "stages_det0_rec1_t2" --mode stages --rec_mk 1 --threads 2 $N
$R "stages_det0_rec0_t2" --mode stages --threads 2 $N
$R "pipe_mk0_t1_repeat" --mode pipeline --threads 1 $N
$R "pipe_mk0_t2_repeat" --mode pipeline --threads 2 $N
$R "pipe_mk0_t0_repeat" --mode pipeline --threads 0 $N
$R "pipe_B_t1" --mode pipeline --img B --threads 1 -n 10 --warm 3
$R "pipe_B_t2" --mode pipeline --img B --threads 2 -n 10 --warm 3
$R "stages_B_det0_rec1_t2" --mode stages --img B --rec_mk 1 --threads 2 -n 10 --warm 3
$R "stages_B_det0_rec0_t2" --mode stages --img B --threads 2 -n 10 --warm 3
echo MATRIX2_DONE >> results/results.jsonl
