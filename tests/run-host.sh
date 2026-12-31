#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
dir="$PWD/build/host"
mkdir -p "$dir"
blood build euphonia.main --release --emit cdylib --emit-header "$dir/euphonia.h" -o "$dir/libeuphonia_core.so"
cc -std=c17 -O2 -Wall -Wextra -fPIC -shared -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" -I"$dir" \
    android/host/euphonia_jni.c -L"$dir" -leuphonia_core -Wl,-rpath,'$ORIGIN' -o "$dir/libeuphonia_jni.so"
javac -d "$dir" android/java/com/euphonia/blood/BloodBridge.java tests/ResonanceTest.java
java -ea -Djava.library.path="$dir" -cp "$dir" com.euphonia.blood.ResonanceTest
if [[ -n "${EUPHONIA_CPP:-}" ]]; then
    g++ -std=c++17 -O3 -iquote "$dir" -I"$EUPHONIA_CPP" tests/compare.cpp "$EUPHONIA_CPP/ParametricEq.cpp" \
        -L"$dir" -leuphonia_core -Wl,-rpath,'$ORIGIN' -o "$dir/compare-eq"
    "$dir/compare-eq"
fi
