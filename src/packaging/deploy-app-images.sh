#!/usr/bin/env bash
#
# Deploys the tmog app images built by the "app images" GitHub Actions workflow to the shared drive.
#
# Run this on a Mac (it re-signs the Mac app) from a checkout of the same commit the workflow built,
# after building the prod jar there (mvn clean package; needs ~/ssl/code-cert/2018/sage.properties).
# Requires the GitHub CLI (gh) and ssh access to the deploy host.
#
# Steps:
#   1. download the Mac and Windows images from the workflow run
#   2. replace the dev jar in each image with target/tmog-<version>-prod.jar
#   3. re-sign the Mac app (ad hoc), since its contents changed
#   4. copy both images to <deploy-root>/deploy/app/<date> on the deploy host and make that the "current" copy
#
# The resulting layout matches what the Mac launchers and Windows shortcuts expect:
#   <deploy-root>/deploy/app/current/mac/tmog.app
#   <deploy-root>/deploy/app/current/windows/tmog.exe
#
# usage: deploy-app-images.sh <workflow-run-id> <deploy-root> [<deploy-root> ...]
#
# e.g.:  deploy-app-images.sh 12345678901 /groups/flylight/flylight/tmog /groups/projtechres/projtechres/tmog

set -euo pipefail

DEPLOY_HOST="c13u01.int.janelia.org"
GITHUB_REPO="JaneliaSciComp/tmog"

if (( $# < 2 )); then
  echo "usage: $(basename "$0") <workflow-run-id> <deploy-root> [<deploy-root> ...]" >&2
  exit 1
fi

RUN_ID="$1"
shift
DEPLOY_ROOTS=( "$@" )

for ROOT in "${DEPLOY_ROOTS[@]}"; do
  if [[ "${ROOT}" != /* ]]; then
    echo "ERROR: deploy root must be an absolute path: ${ROOT}" >&2
    exit 1
  fi
done

SCRIPT_DIR=$(cd "$(dirname "$0")" && pwd)
REPO_DIR=$(cd "${SCRIPT_DIR}/../.." && pwd)

shopt -s nullglob
PROD_JARS=( "${REPO_DIR}"/target/tmog-*-prod.jar )
shopt -u nullglob
if (( ${#PROD_JARS[@]} != 1 )); then
  echo "ERROR: expected exactly one ${REPO_DIR}/target/tmog-*-prod.jar, found ${#PROD_JARS[@]} (run mvn clean package first)" >&2
  exit 1
fi
PROD_JAR="${PROD_JARS[0]}"
VERSION=$(basename "${PROD_JAR}" | sed -nE 's/^tmog-(.+)-prod\.jar$/\1/p')

# make sure the prod jar was built from the commit the workflow run built
RUN_SHA=$(gh run view "${RUN_ID}" --repo "${GITHUB_REPO}" --json headSha --jq .headSha)
LOCAL_SHA=$(git -C "${REPO_DIR}" rev-parse HEAD)
if [[ "${RUN_SHA}" != "${LOCAL_SHA}" ]]; then
  echo "ERROR: workflow run ${RUN_ID} built ${RUN_SHA}, but this checkout is at ${LOCAL_SHA}" >&2
  exit 1
fi

WORK_DIR="${REPO_DIR}/target/deploy"
ARTIFACTS_DIR="${WORK_DIR}/artifacts"
PACKAGES_DIR="${WORK_DIR}/packages"
rm -rf "${WORK_DIR}"
mkdir -p "${ARTIFACTS_DIR}" "${PACKAGES_DIR}/mac" "${PACKAGES_DIR}/windows"

echo "downloading app images from workflow run ${RUN_ID} ..."
gh run download "${RUN_ID}" --repo "${GITHUB_REPO}" --dir "${ARTIFACTS_DIR}"

function findArchive {
  local PLATFORM="$1"
  local ARCHIVE
  ARCHIVE=$(find "${ARTIFACTS_DIR}" -name "tmog-${VERSION}-${PLATFORM}.tar.gz" | head -1)
  if [[ -z "${ARCHIVE}" ]]; then
    echo "ERROR: workflow run ${RUN_ID} has no tmog-${VERSION}-${PLATFORM}.tar.gz" >&2
    exit 1
  fi
  echo "${ARCHIVE}"
}

MAC_ARCHIVE=$(findArchive mac)
WINDOWS_ARCHIVE=$(findArchive windows)

tar -xzf "${MAC_ARCHIVE}" -C "${PACKAGES_DIR}/mac"
# the Windows image is a tmog directory; deploy its contents directly under windows (tmog.exe, app, runtime)
tar -xzf "${WINDOWS_ARCHIVE}" -C "${PACKAGES_DIR}/windows" --strip-components 2

MAC_APP="${PACKAGES_DIR}/mac/tmog.app"
MAC_JAR="${MAC_APP}/Contents/app/tmog.jar"
WINDOWS_JAR="${PACKAGES_DIR}/windows/app/tmog.jar"
for JAR in "${MAC_JAR}" "${WINDOWS_JAR}"; do
  if [[ ! -f "${JAR}" ]]; then
    echo "ERROR: unexpected image layout, missing ${JAR}" >&2
    exit 1
  fi
  cp "${PROD_JAR}" "${JAR}"
done
echo "replaced image jars with ${PROD_JAR}"

# the jar swap invalidates the app's signature, so re-sign it ad hoc (Apple Silicon requires a signature)
xattr -cr "${MAC_APP}"
codesign --force --deep --sign - "${MAC_APP}"
codesign --verify --deep --strict "${MAC_APP}"
echo "re-signed ${MAC_APP}"

DATE_TAG=$(date +"%Y%m%d_%H%M%S")

echo
echo "Ready to deploy tmog ${VERSION} (${LOCAL_SHA:0:7}) to ${DEPLOY_HOST}:"
for ROOT in "${DEPLOY_ROOTS[@]}"; do
  echo "  ${ROOT}/deploy/app/${DATE_TAG}  (and replace ${ROOT}/deploy/app/current)"
done
read -r -p "Continue? [y/N] " ANSWER
if [[ "${ANSWER}" != "y" && "${ANSWER}" != "Y" ]]; then
  echo "not deployed; images are in ${PACKAGES_DIR}"
  exit 0
fi

for ROOT in "${DEPLOY_ROOTS[@]}"; do
  DATED_DIR="${ROOT}/deploy/app/${DATE_TAG}"
  CURRENT_DIR="${ROOT}/deploy/app/current"
  echo "deploying to ${DEPLOY_HOST}:${DATED_DIR} ..."
  ssh "${DEPLOY_HOST}" "mkdir -p '${DATED_DIR}'"
  rsync -a "${PACKAGES_DIR}/" "${DEPLOY_HOST}:${DATED_DIR}/"
  ssh "${DEPLOY_HOST}" "rm -rf '${CURRENT_DIR}' && cp -a '${DATED_DIR}' '${CURRENT_DIR}'"
done

echo "done"
