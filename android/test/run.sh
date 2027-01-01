#!/bin/sh
# One test on the running virtual phone: camera, update, place (the camera app), purchase or warehouse with -link, -photo or -update
mkdir -p shots; T=camera; N=
case "$1" in
  update) N=apk/camera-test-newer.apk;; place) N=place;;
  purchase*) T=purchase; export TEAM=p PART=${1#purchase} NEWER=apk/purchase-test-newer.apk;; warehouse*) T=warehouse; export TEAM=q PART=${1#warehouse} NEWER=apk/warehouse-test-newer.apk;;
  stock*) T=stock; export TEAM=s PART=${1#stock} NEWER=apk/stock-test-newer.apk;;
esac
case "$1" in *-old-*) T=$T-old;; esac
node android/test/run.mjs apk/$T-test.apk shots $N 2>&1 | tee shots/out.txt
grep -q ' passed$' shots/out.txt && ! grep -q '^FAIL' shots/out.txt
