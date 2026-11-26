#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/test-classes
javac -encoding UTF-8 -d build/test-classes app/src/main/java/com/amali/netraqeeb/RateMath.java app/src/main/java/com/amali/netraqeeb/WindowMath.java tools/RateMathSmokeTest.java tools/WindowMathSmokeTest.java app/src/main/java/com/amali/netraqeeb/PeriodBounds.java tools/PeriodBoundsSmokeTest.java app/src/main/java/com/amali/netraqeeb/ActivityVisibility.java tools/ActivityVisibilitySmokeTest.java
java -cp build/test-classes RateMathSmokeTest

java -cp build/test-classes WindowMathSmokeTest

java -cp build/test-classes PeriodBoundsSmokeTest

java -cp build/test-classes ActivityVisibilitySmokeTest
