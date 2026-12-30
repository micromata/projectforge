#!/bin/bash
#
# Builds ProjectForge's image for the Micromata Hub: the boot jar without the pinned plugins (-Ppf.pinnedPlugins=false;
# the Hub mode refuses the CVE-Pilot, a product of its own there, dev-docs/m-hub.md), then the image of the
# Dockerfile (docker/build-local.sh). No extra plugin either (-Ppf.extraPlugins=, whatever PF_EXTRA_PLUGINS says).
# The connector runs it as user 1001 (its pod's securityContext; not the uid of the image's user projectforge) with a
# read-only root file system, its home on a claim and /tmp an emptyDir.
#
# Usage:
#   docker/build-hub.sh [-t TAG] [-p PLATFORM] [-f]
#
# Options:
#   -t, --tag TAG         Image tag (default: projectforge-hub:<version of gradle.properties>)
#   -p, --platform PLAT   Target platform, e. g. linux/amd64 (buildx)
#   -f, --fresh           Pulls the base image and builds without layer cache (current security updates)
#   -h, --help            Show this help
#
# The boot jar of projectforge-application/build/libs is overwritten (a later release build pins the plugins again).
# Stop a server running from this worktree first: its jar would be replaced under it.

set -euo pipefail

BASE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
VERSION=$(sed -n 's/^version[[:space:]]*=[[:space:]]*//p' "${BASE_DIR}/gradle.properties" | tr -d '\r[:space:]')
if [ -z "$VERSION" ]; then
  echo "Error: no version in gradle.properties" >&2
  exit 1
fi
IMAGE_TAG="projectforge-hub:${VERSION}"
# Passed on to build-local.sh (a string each, not an array: an empty array is unbound for set -u in bash 3.2).
PLATFORM=""
FRESH=""

while [ $# -gt 0 ]; do
  case "$1" in
    -t | --tag)
      IMAGE_TAG="$2"
      shift 2
      ;;
    -p | --platform)
      PLATFORM="$2"
      shift 2
      ;;
    -f | --fresh)
      FRESH=--fresh
      shift
      ;;
    -h | --help)
      sed -n '3,20p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
      exit 0
      ;;
    *)
      echo "Error: unknown option '$1'" >&2
      exit 1
      ;;
  esac
done

cd "$BASE_DIR"
command -v unzip >/dev/null || { echo "Error: unzip is needed for the check of the jar" >&2; exit 1; }
./gradlew --no-watch-fs :projectforge-application:bootJar -Ppf.pinnedPlugins=false -Ppf.extraPlugins= -x test

JAR="projectforge-application/build/libs/projectforge-application-${VERSION}.jar"
if [ ! -f "$JAR" ]; then
  echo "Error: no boot jar $JAR" >&2
  exit 1
fi
# Never an image for the Hub with a plugin the Hub mode refuses (MHubService: cveradar, cvepilot) or one of
# plugins-bin in it (ProjectForge would refuse to start). The listing read whole first (a grep -q in a pipe could
# end unzip early, and pipefail would take that for no match).
listing=$(unzip -Z1 "$JAR")
libs=$(grep '^BOOT-INF/lib/' <<<"$listing" || true)
if [ -z "$libs" ]; then
  echo "Error: no libraries in $JAR" >&2
  exit 1
fi
# Matched in bash, not by grep (a name with regex characters, a failing grep: no match, the guard open).
shopt -s nocasematch
refused=(cveradar cvepilot)
for name in "${refused[@]}"; do
  if [[ "$libs" == *"$name"* ]]; then
    echo "Error: $JAR contains the plugin $name" >&2
    exit 1
  fi
done
# Each pin by its name and by the jar it puts in (the last segment of its url).
for pin in plugins-bin/*.properties; do
  if [ ! -e "$pin" ]; then continue; fi
  name=$(basename "$pin" .properties)
  url=$(sed -n 's/^url[[:space:]]*=[[:space:]]*//p' "$pin" | tr -d '\r')
  if [ -z "$url" ]; then
    echo "Error: $pin has no url" >&2
    exit 1
  fi
  if [[ "$libs" == *"$name"* || $'\n'"$libs"$'\n' == *$'\n'"BOOT-INF/lib/${url##*/}"$'\n'* ]]; then
    echo "Error: $JAR contains the pinned plugin $name (${url##*/})" >&2
    exit 1
  fi
done
shopt -u nocasematch

set -- -j "$JAR" -t "$IMAGE_TAG"
if [ -n "$PLATFORM" ]; then set -- "$@" --platform "$PLATFORM"; fi
if [ -n "$FRESH" ]; then set -- "$@" "$FRESH"; fi
docker/build-local.sh "$@"
