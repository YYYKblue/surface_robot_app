#!/usr/bin/env bash
set -eo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
ws=${1:?Pass the workspace path printed by rtk-linux-build.sh}
source /opt/ros/humble/setup.bash
report="$root/app/build/reports/contracts"
mkdir -p "$report"
cd "$ws"
export PYTHONPATH="$root/tools/ros:$PWD/test-deps:${PYTHONPATH:-}" PAD_REPORT="$report"
source install/local_setup.bash
export ROS_LOCALHOST_ONLY=1 RMW_IMPLEMENTATION=rmw_cyclonedds_cpp
export CYCLONEDDS_URI="file://$PWD/src/f1_lidar_driver/test/cyclonedds_localhost.xml"
export OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=1 ROS_LOG_DIR="$PWD/roslogs"
export ROS_DOMAIN_ID=163
grep -m1 '<version>' /opt/ros/humble/share/cartographer/package.xml
python3 -c 'import websockets, serial, scipy, pyproj, cv2, transforms3d, yaml'
ros2 pkg prefix f1_mapping_bringup
ros2 pkg prefix f1_localization
python3 -m pytest -p capture_rtk -q --tb=short --disable-warnings --junitxml="$report/ros-water.xml" \
  src/f1_operator_gateway/test/test_water_runtime_ros.py \
  src/f1_operator_gateway/test/test_{task_control,runtime,node_intent}.py \
  src/f1_mapping_bringup/test/test_gnss.py \
  src/f1_area_patrol/test/test_ros_patrol.py -k 'not simulated_bridge' |& tee "$report/ros-water.log"
