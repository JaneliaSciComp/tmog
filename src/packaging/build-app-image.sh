#!/usr/bin/env bash
#
# Builds a tmog app image (application + bundled Java runtime) for the current platform with jpackage,
# and archives it as <output-dir>/tmog-<version>-<platform>.tar.gz.
#
# jpackage can only build for the platform it runs on, so the GitHub Actions workflow
# (.github/workflows/app-images.yml) runs this on macOS (Apple Silicon) and Windows runners.
# It also works locally on a Mac for testing.
#
# The image contains no database credentials: tmog reads sage.properties from the directory of the
# config file it opens (see AbstractDao), so the same image is used for development and production.
#
# usage: build-app-image.sh <tmog-jar> <output-dir>

set -euo pipefail

if (( $# != 2 )); then
  echo "usage: $(basename "$0") <tmog-jar> <output-dir>" >&2
  exit 1
fi

JAR="$1"
OUT_DIR="$2"

SCRIPT_DIR=$(cd "$(dirname "$0")" && pwd)
IMAGES_DIR=$(cd "${SCRIPT_DIR}/../main/resources/images" && pwd)

if [[ ! -f "${JAR}" ]]; then
  echo "ERROR: missing jar ${JAR}" >&2
  exit 1
fi

# tmog-4.5.5-dev.jar -> 4.5.5
VERSION=$(basename "${JAR}" | sed -nE 's/^tmog-([0-9]+(\.[0-9]+)*)(-[a-z]+)?\.jar$/\1/p')
if [[ -z "${VERSION}" ]]; then
  echo "ERROR: cannot parse version from jar name ${JAR}" >&2
  exit 1
fi

case "$(uname -s)" in
  Darwin)               PLATFORM="mac" ;;
  MINGW*|MSYS*|CYGWIN*) PLATFORM="windows" ;;
  *)
    echo "ERROR: unsupported platform $(uname -s)" >&2
    exit 1
    ;;
esac

INPUT_DIR="${OUT_DIR}/input"
IMAGE_DIR="${OUT_DIR}/image"
rm -rf "${INPUT_DIR}" "${IMAGE_DIR}"
mkdir -p "${INPUT_DIR}" "${IMAGE_DIR}"

# use a fixed jar name so that the deploy script can replace it without touching the launcher config
cp "${JAR}" "${INPUT_DIR}/tmog.jar"

JPACKAGE_ARGS=(
  --type app-image
  --name tmog
  --app-version "${VERSION}"
  --vendor "HHMI Janelia Research Campus"
  --input "${INPUT_DIR}"
  --main-jar tmog.jar
  --main-class org.janelia.it.ims.tmog.JaneliaTransmogrifier
  --java-options -Xms264m
  --java-options -Xmx1024m
  --dest "${IMAGE_DIR}"
)

if [[ "${PLATFORM}" == "mac" ]]; then
  JPACKAGE_ARGS+=( --icon "${IMAGES_DIR}/tmog.icns" --mac-package-identifier org.janelia.tmog )
else
  JPACKAGE_ARGS+=( --icon "${IMAGES_DIR}/tmog.ico" )
fi

echo "running jpackage ${JPACKAGE_ARGS[*]}"
jpackage "${JPACKAGE_ARGS[@]}"

# tar keeps the executable bits and symlinks that a plain artifact upload would lose
ARCHIVE="${OUT_DIR}/tmog-${VERSION}-${PLATFORM}.tar.gz"
tar -czf "${ARCHIVE}" -C "${IMAGE_DIR}" .
echo "created ${ARCHIVE}"
