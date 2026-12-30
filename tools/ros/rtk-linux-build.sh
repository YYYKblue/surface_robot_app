#!/usr/bin/env bash
# Build a clean copy of the pinned robot source, independent of checkout line endings.
set -eo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
cd "$root"
ref=${1:-reference/surface_robot_RTK_20261215}
pin=4d4a778566b1cb9d36299fbba9edc9722bcb17a5
git -C "$ref" cat-file -e "$pin:src"
source /opt/ros/humble/setup.bash
report="$root/app/build/reports/contracts"
mkdir -p "$report"
mkdir -p "$HOME/.cache"
workspace=$(mktemp -d "$HOME/.cache/pad-rtk-4d4a778.XXXXXXXX")
echo "ROS workspace: $workspace"
git -C "$ref" archive "$pin" src | tar -xf - -C "$workspace"
cd "$workspace"
export CMAKE_BUILD_PARALLEL_LEVEL=2 MAKEFLAGS=-j2
colcon build --base-paths src --packages-up-to f1_operator_gateway --executor sequential \
    --cmake-args -DAMENT_CMAKE_SYMLINK_INSTALL=OFF -DCMAKE_BUILD_TYPE=Release |& tee "$report/rtk-linux-build.log"
echo "Run: tools/ros/rtk-linux-test.sh $workspace"
