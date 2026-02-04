@echo off
REM Launch script for Simple IDE on Windows
REM Assumes JARs are in 'lib' and classes in 'bin' relative to this script

REM Set the working directory to the script's location (handles running from elsewhere)
cd /d "%~dp0"

REM Run the Java application
java -cp "bin;lib/*" IDE1

REM Optional: Pause to see output/errors if the IDE closes immediately
REM pause