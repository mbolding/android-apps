#!/bin/bash
# Setup script for the Claude Code cloud environment used by this repo's project.
# Paste it into the environment's "Setup script" box (or choose this file there).
# It runs as root on Ubuntu 24.04 before Claude starts, and the result is cached
# for later sessions if it finishes in about five minutes.
#
# Needs these hosts in the environment's Allowed domains (on top of the defaults):
#   dl.google.com
#   dl-ssl.google.com
# and the environment variable  ANDROID_HOME=/opt/android-sdk
#
# Installs: JDK 25 (the Gradle daemon asks for it), the Android command-line tools,
# platform-tools, platform 36 and build-tools 36. Never fails the session: if a step
# can't download, the session still starts and Claude reports what's missing.

SDK=/opt/android-sdk
# If this download ever 404s, take the current file name from
# https://developer.android.com/studio#command-line-tools-only
TOOLS_ZIP=commandlinetools-linux-13114758_latest.zip

{
  apt-get update -qq && apt-get install -y -qq openjdk-25-jdk-headless unzip
} >/tmp/setup-apt.log 2>&1 &

{
  mkdir -p "$SDK/cmdline-tools"
  cd /tmp || exit 0
  if [ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
    curl -fsSL -o tools.zip "https://dl.google.com/android/repository/$TOOLS_ZIP" &&
      rm -rf "$SDK/cmdline-tools/latest" cmdline-tools &&
      python3 -c "import zipfile; zipfile.ZipFile('tools.zip').extractall('.')" &&
      mv cmdline-tools "$SDK/cmdline-tools/latest" &&
      chmod +x "$SDK/cmdline-tools/latest/bin/"*
  fi
} >/tmp/setup-sdk.log 2>&1 &

wait

if [ -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
  export ANDROID_HOME=$SDK
  yes | "$SDK/cmdline-tools/latest/bin/sdkmanager" --licenses >/dev/null 2>&1 || true
  "$SDK/cmdline-tools/latest/bin/sdkmanager" "platform-tools" "platforms;android-36" "build-tools;36.0.0" \
    >>/tmp/setup-sdk.log 2>&1 || true
fi

# Let every shell find the SDK, even if the environment variable wasn't set.
cat >/etc/profile.d/android-sdk.sh <<EOF
export ANDROID_HOME=$SDK
export ANDROID_SDK_ROOT=$SDK
export PATH=\$PATH:$SDK/platform-tools:$SDK/cmdline-tools/latest/bin
EOF

exit 0
