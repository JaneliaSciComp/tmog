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
#   2. copy both images to <deploy-root>/deploy/app/<date> on the deploy host and point the "current" link at it
#
# The resulting layout matches what the Mac launchers and Windows shortcuts expect:
#   <deploy-root>/deploy/app/current/mac/tmog.app
#   <deploy-root>/deploy/app/current/windows/tmog.exe
#
# usage: deploy-app-images.sh [--run-id <workflow-run-id>] [--branch <branch>] [--deploy-root <deploy-root>] ...
#
#   --run-id       id of the "app images" workflow run to deploy; when omitted, the recent runs for
#                  --branch are listed and you are asked to pick one (default: the latest successful run)
#   --branch       branch whose runs are listed when --run-id is omitted (default: DEFAULT_BRANCH below)
#   --deploy-root  absolute path of a tmog deploy root; repeat to deploy to several roots
#                  (default: DEFAULT_DEPLOY_ROOT below)
#
# e.g.:  deploy-app-images.sh
#        deploy-app-images.sh --branch master \
#                             --deploy-root /groups/flylight/flylight/tmog --deploy-root /groups/projtechres/projtechres/tmog

set -euo pipefail

DEPLOY_HOST="trautmane-dev.int.janelia.org"
GITHUB_REPO="JaneliaSciComp/tmog"
WORKFLOW="app-images.yml"
DEFAULT_BRANCH="2027-revamp"
DEFAULT_DEPLOY_ROOT="/groups/scicompsoft/home/trautmane/tmog/2027"

function usage {
  echo "usage: $(basename "$0") [--run-id <workflow-run-id>] [--branch <branch>] [--deploy-root <deploy-root>] ...
       (branch defaults to ${DEFAULT_BRANCH}, deploy root defaults to ${DEFAULT_DEPLOY_ROOT})" >&2
  exit "${1:-1}"
}

RUN_ID=""
BRANCH="${DEFAULT_BRANCH}"
DEPLOY_ROOTS=()

while (( $# > 0 )); do
  case "$1" in
    --run-id)
      (( $# > 1 )) || usage
      RUN_ID="$2"
      shift 2
      ;;
    --branch)
      (( $# > 1 )) || usage
      BRANCH="$2"
      shift 2
      ;;
    --deploy-root)
      (( $# > 1 )) || usage
      DEPLOY_ROOTS+=( "$2" )
      shift 2
      ;;
    -h|--help)
      usage 0
      ;;
    *)
      echo "ERROR: unknown argument: $1" >&2
      usage
      ;;
  esac
done

if (( ${#DEPLOY_ROOTS[@]} == 0 )); then
  DEPLOY_ROOTS=( "${DEFAULT_DEPLOY_ROOT}" )
fi

for ROOT in "${DEPLOY_ROOTS[@]}"; do
  if [[ "${ROOT}" != /* ]]; then
    echo "ERROR: deploy root must be an absolute path: ${ROOT}" >&2
    exit 1
  fi
done

if [[ -z "${RUN_ID}" ]]; then
  echo "recent ${WORKFLOW} runs for branch ${BRANCH}:"
  echo
  gh run list --repo "${GITHUB_REPO}" --workflow "${WORKFLOW}" --branch "${BRANCH}" --limit 5
  LATEST_SUCCESSFUL_RUN_ID=$(gh run list --repo "${GITHUB_REPO}" --workflow "${WORKFLOW}" --branch "${BRANCH}" \
                                         --status success --limit 1 --json databaseId --jq '.[0].databaseId // empty')
  echo
  if [[ -n "${LATEST_SUCCESSFUL_RUN_ID}" ]]; then
    read -r -p "Run id to deploy [${LATEST_SUCCESSFUL_RUN_ID}]: " RUN_ID
    RUN_ID="${RUN_ID:-${LATEST_SUCCESSFUL_RUN_ID}}"
  else
    read -r -p "Run id to deploy (no successful runs found for ${BRANCH}): " RUN_ID
  fi
fi

if [[ ! "${RUN_ID}" =~ ^[0-9]+$ ]]; then
  echo "ERROR: invalid workflow run id: '${RUN_ID}'" >&2
  exit 1
fi

RUN_INFO=$(gh run view "${RUN_ID}" --repo "${GITHUB_REPO}" --json headSha,headBranch,conclusion \
                       --jq '"\(.headSha) \(.headBranch) \(.conclusion)"')
read -r RUN_SHA RUN_BRANCH RUN_CONCLUSION <<< "${RUN_INFO}"
if [[ "${RUN_CONCLUSION}" != "success" ]]; then
  echo "ERROR: workflow run ${RUN_ID} did not succeed (conclusion: ${RUN_CONCLUSION:-still running})" >&2
  exit 1
fi

WORK_DIR=$(mktemp -d "${TMPDIR:-/tmp}/tmog-deploy.XXXXXX")
ARTIFACTS_DIR="${WORK_DIR}/artifacts"
PACKAGES_DIR="${WORK_DIR}/packages"
mkdir -p "${ARTIFACTS_DIR}" "${PACKAGES_DIR}/mac" "${PACKAGES_DIR}/windows"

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
echo "Ready to deploy tmog ${VERSION} (branch ${RUN_BRANCH}, commit ${RUN_SHA:0:7}) to ${DEPLOY_HOST}:"
for ROOT in "${DEPLOY_ROOTS[@]}"; do
  echo "  ${ROOT}/deploy/app/${DATE_TAG}  (and point ${ROOT}/deploy/app/current at it)"
done
read -r -p "Continue? [y/N] " ANSWER
if [[ "${ANSWER}" != "y" && "${ANSWER}" != "Y" ]]; then
  echo "not deployed; images are in ${PACKAGES_DIR}"
  exit 0
fi

for ROOT in "${DEPLOY_ROOTS[@]}"; do
  DATED_DIR="${ROOT}/deploy/app/${DATE_TAG}"
  APP_DIR="${ROOT}/deploy/app"
  echo "deploying to ${DEPLOY_HOST}:${DATED_DIR} ..."
  ssh "${DEPLOY_HOST}" "mkdir -p '${DATED_DIR}'"
  rsync -a "${PACKAGES_DIR}/" "${DEPLOY_HOST}:${DATED_DIR}/"
  # current is a relative link (so it resolves on every client mount) switched with an atomic rename;
  # a current directory left by an older deploy is removed first
  ssh "${DEPLOY_HOST}" "cd '${APP_DIR}' &&
                        if [ -d current ] && [ ! -L current ]; then rm -rf current; fi &&
                        ln -sfn '${DATE_TAG}' current.new &&
                        mv -Tf current.new current"
done

rm -rf "${WORK_DIR}"
echo "done"
