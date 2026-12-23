#!/usr/bin/env bash
#
# Deploys the tmog app images built by the "app images" GitHub Actions workflow to the shared drive.
#
# The images contain no database credentials: tmog reads sage.properties (and an optional log4j2.xml)
# from the directory of the config file it opens, or that directory's parent.  See BUILD.md.
#
# Requires the GitHub CLI (gh) and ssh access to the deploy host.
#
# Steps:
#   1. download the Mac and Windows images from the workflow run
#   2. copy both images to <deploy-root>/deploy/app/<date> on the deploy host and make that the "current" copy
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

WORK_DIR=$(mktemp -d "${TMPDIR:-/tmp}/tmog-deploy.XXXXXX")
ARTIFACTS_DIR="${WORK_DIR}/artifacts"
PACKAGES_DIR="${WORK_DIR}/packages"
mkdir -p "${ARTIFACTS_DIR}" "${PACKAGES_DIR}/mac" "${PACKAGES_DIR}/windows"

RUN_SHA=$(gh run view "${RUN_ID}" --repo "${GITHUB_REPO}" --json headSha --jq .headSha)

echo "downloading app images from workflow run ${RUN_ID} ..."
gh run download "${RUN_ID}" --repo "${GITHUB_REPO}" --dir "${ARTIFACTS_DIR}"

function findArchive {
  local PLATFORM="$1"
  local ARCHIVES
  ARCHIVES=$(find "${ARTIFACTS_DIR}" -name "tmog-*-${PLATFORM}.tar.gz")
  if [[ $(echo "${ARCHIVES}" | grep -c .) -ne 1 ]]; then
    echo "ERROR: expected one ${PLATFORM} image in workflow run ${RUN_ID}, found: ${ARCHIVES:-none}" >&2
    exit 1
  fi
  echo "${ARCHIVES}"
}

MAC_ARCHIVE=$(findArchive mac)
WINDOWS_ARCHIVE=$(findArchive windows)
VERSION=$(basename "${MAC_ARCHIVE}" | sed -E 's/^tmog-(.+)-mac\.tar\.gz$/\1/')

tar -xzf "${MAC_ARCHIVE}" -C "${PACKAGES_DIR}/mac"
# the Windows image is a tmog directory; deploy its contents directly under windows (tmog.exe, app, runtime)
tar -xzf "${WINDOWS_ARCHIVE}" -C "${PACKAGES_DIR}/windows" --strip-components 2

for EXPECTED in "${PACKAGES_DIR}/mac/tmog.app/Contents/app/tmog.jar" "${PACKAGES_DIR}/windows/tmog.exe"; do
  if [[ ! -f "${EXPECTED}" ]]; then
    echo "ERROR: unexpected image layout, missing ${EXPECTED}" >&2
    exit 1
  fi
done

DATE_TAG=$(date +"%Y%m%d_%H%M%S")

echo
echo "Ready to deploy tmog ${VERSION} (commit ${RUN_SHA:0:7}) to ${DEPLOY_HOST}:"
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

rm -rf "${WORK_DIR}"
echo "done"
