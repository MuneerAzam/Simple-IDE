#!/bin/bash
# Launch script for Simple IDE on Linux/macOS
# Assumes JARs are in 'lib' and classes in 'bin' relative to this script

# Get the directory where the script resides
SCRIPT_DIR=$( cd -- "$( dirname -- "${BASH_SOURCE[0]}" )" &> /dev/null && pwd )

java -cp "$SCRIPT_DIR/bin:$SCRIPT_DIR/lib/*" IDE1