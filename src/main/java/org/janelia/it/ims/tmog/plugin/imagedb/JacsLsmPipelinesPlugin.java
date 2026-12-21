/*
 * Copyright (c) 2016 Howard Hughes Medical Institute.
 * All rights reserved.
 * Use is subject to Janelia Farm Research Campus Software Copyright 1.1
 * license terms (http://license.janelia.org/license/jfrc_copyright_1_1.html).
 */

package org.janelia.it.ims.tmog.plugin.imagedb;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.janelia.it.ims.tmog.DataRow;
import org.janelia.it.ims.tmog.config.PluginConfiguration;
import org.janelia.it.ims.tmog.field.DataField;
import org.janelia.it.ims.tmog.field.StaticDataModel;
import org.janelia.it.ims.tmog.plugin.ExternalSystemException;
import org.janelia.it.ims.tmog.plugin.PluginDataRow;
import org.janelia.it.ims.tmog.plugin.PropertyTokenList;
import org.janelia.it.ims.tmog.plugin.RelativePathUtil;
import org.janelia.it.ims.tmog.plugin.RowListener;
import org.janelia.it.ims.tmog.plugin.SessionListener;
import org.janelia.it.utils.HttpClientUtil;

/**
 * This plug-in invokes the JACS lsm pipelines API.
 *
 * @author Eric Trautman
 */
public class JacsLsmPipelinesPlugin
        implements RowListener, SessionListener {

    public static final String DATA_SET_COLUMN_PROPERTY = "dataSetColumnName";
    public static final String RELATIVE_PATH_DEPTH_PROPERTY = "relativePathDepth";
    public static final String SERVICE_URL_PROPERTY = "serviceUrl";
    public static final String TEST_URL_PROPERTY = "testUrl";

    public static final String DEFAULT_DATA_SET_COLUMN_NAME = "Data Set";

    private String dataSetColumnName;

    /** The number of parent directories to include in item value. */
    private int relativePathDepth = 1;

    /** Parsed configuration tokens for deriving a row specific URL. */
    private PropertyTokenList urlTokens;

    /**
     * Plug-in instances are shared across all session threads,
     * so we need to track relative paths for successfully processed
     * LSM files for each thread.
     */
    private final Map<Thread, Map<String, Set<String>>> threadToDataSetPathMap;

    /**
     * Empty constructor required by
     * {@link org.janelia.it.ims.tmog.config.PluginFactory}.
     */
    public JacsLsmPipelinesPlugin() {
        this.threadToDataSetPathMap = new ConcurrentHashMap<>();
    }

    /**
     * Verifies that the plugin is ready for use by checking external
     * dependencies.
     *
     * @param  config  the plugin configuration.
     *
     * @throws org.janelia.it.ims.tmog.plugin.ExternalSystemException
     *   if the plugin can not be initialized.
     */
    public void init(PluginConfiguration config)
            throws ExternalSystemException {

        this.dataSetColumnName = DEFAULT_DATA_SET_COLUMN_NAME;

        String serviceUrl = null;
        String testUrl = null;

        final Map<String, String> props = config.getProperties();
        String value;
        for (String key : props.keySet()) {
            value = props.get(key);
            switch (key) {
                case SERVICE_URL_PROPERTY:
                    serviceUrl = value;
                    break;
                case TEST_URL_PROPERTY:
                    testUrl = value;
                    break;
                case DATA_SET_COLUMN_PROPERTY:
                    this.dataSetColumnName = value;
                    break;
                case RELATIVE_PATH_DEPTH_PROPERTY:
                    this.relativePathDepth = getPathDepth(value);
                    break;
            }
        }

        // validate configuration
        checkRequiredProperty(SERVICE_URL_PROPERTY, serviceUrl);
        checkRequiredProperty(TEST_URL_PROPERTY, testUrl);

        LOG.info("init: service URL with parameters is {}", serviceUrl);

        try {
            this.urlTokens = new PropertyTokenList(serviceUrl, props);

            if (! isResourceFound(testUrl)) {
                throw new IllegalArgumentException(
                        "The " + TEST_URL_PROPERTY + " property '" + testUrl +
                        "' identifies a non-existent resource.");
            }

        } catch (Exception e) {
            LOG.error(e);
            throw new ExternalSystemException(INIT_FAILURE_MSG + e.getMessage(),
                                              e);
        }

    }

    @Override
    public List<DataRow> startSession(List<DataRow> modelRows) {
        return null; // nothing to do here
    }

    /**
     * For successful events, saves the path of the LSM file.
     *
     * @param  eventType  type of event.
     * @param  row        details about the event.
     *
     * @return the specified row unchanged.
     */
    public PluginDataRow processEvent(RowListener.EventType eventType,
                                      PluginDataRow row) {

        if (RowListener.EventType.END_ROW_SUCCESS.equals(eventType)) {

            final Thread currentThread = Thread.currentThread();
            Map<String, Set<String>> dataSetPathMap =
                    threadToDataSetPathMap.computeIfAbsent(currentThread, k -> new HashMap<>());

            final String dataSet = row.getCoreValue(dataSetColumnName);

            Set<String> lsmPathSet = dataSetPathMap.computeIfAbsent(dataSet, k -> new HashSet<>());

            final String relativePath = RelativePathUtil.getRelativePath(row.getTargetFile(), relativePathDepth);
            lsmPathSet.add(relativePath);
        }

        return row;
    }

    @Override
    public void endSession(String message) {
        submitLaunchRequestForCurrentThread();
    }

    private void checkRequiredProperty(String propertyName,
                                       String value)
            throws ExternalSystemException {
        if ((value == null) || value.isEmpty()) {
            throw new ExternalSystemException(
                    INIT_FAILURE_MSG + "The '" +
                    propertyName + "' property must be defined.");
        }
    }

    private int getPathDepth(String value) throws ExternalSystemException {
        int depth = relativePathDepth;
        boolean invalidValue;
        try {
            depth = Integer.parseInt(value);
            invalidValue = (depth < 1);
        } catch (NumberFormatException e) {
            invalidValue = true;
        }
        if (invalidValue) {
            throw new ExternalSystemException(
                    INIT_FAILURE_MSG +
                    "The '" + RELATIVE_PATH_DEPTH_PROPERTY + "' property '" +
                    value + "' must be a positive integer value.");
        }
        return depth;
    }

    private boolean isResourceFound(String url)
            throws ExternalSystemException {

        boolean isFound;

        int responseCode;
        try {
            final HttpRequest request = HttpRequest.newBuilder(URI.create(url)).HEAD().build();
            responseCode = HttpClientUtil.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            LOG.info("isResourceFound: {} returned for {}", responseCode, url);
            if (responseCode == HttpURLConnection.HTTP_OK) {
                isFound = true;
            } else if (responseCode == HttpURLConnection.HTTP_NOT_FOUND) {
                isFound = false;
            } else {
                throw new ExternalSystemException(
                        "Unexpected response code (" + responseCode +
                        ") returned for " + url + ".");
            }
        } catch (IOException e) {
            throw new ExternalSystemException(
                    "Failed to confirm that resource at " + url + " exists.",
                    e);
        }

        return isFound;
    }

    private void submitLaunchRequestForCurrentThread() {

        final Thread currentThread = Thread.currentThread();
        final Map<String, Set<String>> dataSetPathMap = threadToDataSetPathMap.get(currentThread);

        try {
            for (final String dataSet : dataSetPathMap.keySet()) {
                submitLaunchRequestForDataSet(dataSet, dataSetPathMap.get(dataSet));
            }
        } finally {
            threadToDataSetPathMap.remove(currentThread);
        }

    }

    private void submitLaunchRequestForDataSet(final String dataSet,
                                               final Set<String> lsmPathSet) {

        int responseCode;
        String url = null;
        try {
            // construct URL
            final Map<String, DataField> fieldMap = new HashMap<>();
            fieldMap.put(dataSetColumnName, new StaticDataModel(dataSetColumnName, dataSet));
            final List<String> urlList = urlTokens.deriveValues(fieldMap, true);
            url = urlList.getFirst();

            final String json = convertPathsToJson(lsmPathSet);
            final HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .build();

            final HttpResponse<String> response = HttpClientUtil.send(request, HttpResponse.BodyHandlers.ofString());
            responseCode = response.statusCode();

            final String responseBody = response.body();
            final String logMessage = "submitLaunchRequest: " + responseCode + " returned for " + url +
                                      " with response body " + responseBody;
            if (responseCode == HttpURLConnection.HTTP_CREATED) {
                LOG.info(logMessage);
            } else{
                LOG.error(logMessage);
            }

        } catch (Exception e) {
            LOG.error("failed to submit launch request for {}", url, e);
        }

    }

    private String convertPathsToJson(final Set<String> lsmPathSet) {
        final StringBuilder sb = new StringBuilder(4096);
        sb.append("{\"lsmNames\":[");
        int count = 0;
        for (final String path : lsmPathSet) {
            if (count > 0) {
                sb.append(',');
            }
            sb.append('"');
            sb.append(path);
            sb.append('"');
            count++;
        }
        sb.append("]}");
        return sb.toString();
    }

    private static final Logger LOG = LogManager.getLogger(JacsLsmPipelinesPlugin.class);

    private static final String INIT_FAILURE_MSG = "Failed to initialize JACS LSM Pipelines plug-in.  ";

}