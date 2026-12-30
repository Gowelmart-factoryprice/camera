#!/bin/sh
# One test on the running virtual phone: camera, update, place (the camera app), purchase or warehouse
mkdir -p shots; T=camera; N=
case "$1" in
  update) N=apk/camera-test-newer.apk;; place) N=place;;
  purchase) T=purchase; export TEAM=p NEWER=apk/purchase-test-newer.apk;; warehouse) T=warehouse; export TEAM=q NEWER=apk/warehouse-test-newer.apk;;
esac
node android/test/run.mjs apk/$T-test.apk shots $N > shots/out.txt 2>&1; cat shots/out.txt
grep -q ' passed$' shots/out.txt && ! grep -q '^FAIL' shots/out.txt
