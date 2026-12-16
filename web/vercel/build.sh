#!/usr/bin/env bash
set -euo pipefail

if [[ "$(java -version 2>&1 | sed -n '1p' || true)" != *'version "17.'* ]]; then
    jdk_dir=$(mktemp -d)
    trap 'rm -rf -- "$jdk_dir"' EXIT
    case "$(uname -m)" in
        x86_64) arch=x64 ;;
        aarch64) arch=aarch64 ;;
        *) echo "No Corretto 17 build for architecture $(uname -m)." >&2; exit 1 ;;
    esac
    archive="amazon-corretto-17-$arch-linux-jdk.tar.gz"
    curl_options=(--fail --silent --show-error --location --retry 3 --proto '=https')
    checksum=$(curl "${curl_options[@]}" "https://corretto.aws/downloads/latest_sha256/$archive")
    [[ "$checksum" =~ ^[[:xdigit:]]{64}$ ]] || { echo "Invalid Corretto checksum." >&2; exit 1; }
    curl "${curl_options[@]}" --output "$jdk_dir/$archive" "https://corretto.aws/downloads/latest/$archive"
    printf '%s  %s\n' "$checksum" "$jdk_dir/$archive" | sha256sum --check --status
    tar -xzf "$jdk_dir/$archive" -C "$jdk_dir" --strip-components=1
    export JAVA_HOME="$jdk_dir"
    export PATH="$JAVA_HOME/bin:$PATH"
fi

./android/gradlew -p android -PwebOnly=true :web:jsBrowserDistribution --no-daemon
