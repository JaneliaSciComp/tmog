#!/bin/bash
#
# Deploys transmogrifier config files from src/main/resources to <deploy-root>/deploy/config/<date> on the
# deploy host.  When config names are given, <deploy-root>/deploy/config/current is replaced with them.
# Uncomment or edit the deployConfig calls at the bottom before running.
#
# The database settings (sage.properties) and log4j2.xml live in <deploy-root>/deploy/config, the parent
# of the replaced directories, so deploying configs does not touch them (see BUILD.md).

DEPLOY_HOST="c13u01.int.janelia.org"

set -e

ABSOLUTE_SCRIPT=$(realpath "$0" 2>/dev/null || readlink -f "$0")
SCRIPTS_DIR=$(dirname ${ABSOLUTE_SCRIPT})
SRC_RESOURCES_DIR=$(realpath "${SCRIPTS_DIR}"/../main/resources 2>/dev/null || readlink -f "${SCRIPTS_DIR}"/../main/resources)

DATE_TAG=`date +"%Y%m%d_%H%M%S"`

function deployConfig {

  local DEPLOY_PARENT_DIR="${1}/deploy/config"
  local DATED_DIR="${DEPLOY_PARENT_DIR}/${DATE_TAG}"
  local CURRENT_DIR="${DEPLOY_PARENT_DIR}/current"

  shift 1

  echo "running: ssh ${DEPLOY_HOST} 'mkdir -p ${DATED_DIR}'"

  ssh ${DEPLOY_HOST} "mkdir -p ${DATED_DIR}"

  if (( $# > 0 )); then

    echo """
      deploying $# config file(s) to ${DEPLOY_HOST}:${DATED_DIR} ... """

    for CONFIG_NAME in $*; do
      scp -p ${SRC_RESOURCES_DIR}/transmogrifier_config_${CONFIG_NAME}.xml ${DEPLOY_HOST}:${DATED_DIR}
    done

    # update current config copy
    ssh ${DEPLOY_HOST} "rm -rf ${CURRENT_DIR}; mkdir -p ${CURRENT_DIR}; cp -r ${DATED_DIR}/* ${CURRENT_DIR}; chmod 664 ${CURRENT_DIR}/*.xml"

  else

    echo """
      deploying ALL config file(s) to ${DEPLOY_HOST}:${DATED_DIR} ... """

    scp -p ${SRC_RESOURCES_DIR}/transmogrifier_config* ${DEPLOY_HOST}:${DATED_DIR}

  fi

}

# deploy configs to appropriate areas
#deployConfig /groups/flylight/flylight/tmog flylight_flip flylight_polarity flylight_test split_screen_review
#deployConfig /groups/projtechres/projtechres/tmog projtechres

# legacy (to be migrated from java web start) configs:
#deployConfig /groups/leet/leetimg/leetlab/tmog leet_lineage
#deployConfig /groups/magee/mageelab/tmog magee_simon_linker
#deployConfig /groups/svoboda/wdbp/tmog svoboda_wdbp_mainwc svoboda_wdbp_simon_linker wdbp
#deployConfig /groups/zlatic/zlaticlab/tmog zlatic zlatic_closed_loop zlatic_odor
#deployConfig /nrs/zlatic/zlaticlab/tmog zlatic_fpga

# deploy everything to central location for later individual distribution (as needed)
deployConfig /groups/scicompsoft/home/trautmane/tmog
