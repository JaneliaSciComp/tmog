/*
 * Copyright (c) 2012 Howard Hughes Medical Institute.
 * All rights reserved.
 * Use is subject to Janelia Farm Research Campus Software Copyright 1.1
 * license terms (http://license.janelia.org/license/jfrc_copyright_1_1.html).
 */

package org.janelia.it.ims.tmog.filefilter;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HashSet;
import java.util.Set;

import org.apache.logging.log4j.Logger;
import org.janelia.it.ims.tmog.target.FileTargetNamer;
import org.janelia.it.utils.HttpClientUtil;

/**
 * This filter accepts files whose names either match or do not match
 * a set of names returned from a REST query.
 *
 * @author Eric Trautman
 */
public class QueryFilter extends javax.swing.filechooser.FileFilter
        implements java.io.FileFilter {

    private final String queryUrl;
    private final boolean includeMatchedFiles;
    private final Set<String> queryResults;
    private final FileTargetNamer targetNamer;

    public QueryFilter(String queryUrl,
                       boolean includeMatchedFiles,
                       FileTargetNamer targetNamer)
            throws IllegalArgumentException {
        
        this.queryUrl = queryUrl;
        this.includeMatchedFiles = includeMatchedFiles;
        this.targetNamer = targetNamer;
        this.queryResults = new HashSet<>(1024);

        executeHttpQuery(queryUrl);

        LOG.info("retrieved {} results from {}", queryResults.size(), queryUrl);
    }

    public String getDescription() {
        StringBuilder sb = new StringBuilder();
        sb.append("Files ");
        if (! includeMatchedFiles) {
            sb.append("not ");
        }
        sb.append("in ");
        sb.append(queryUrl);
        return sb.toString();
    }

    public boolean accept(File pathname) {
        String targetName;
        if (targetNamer == null) {
            targetName = pathname.getName();
        } else {
            targetName = targetNamer.getName(pathname);
        }
        
        boolean isAccepted;
        if (includeMatchedFiles) {
            isAccepted = queryResults.contains(targetName);
        } else {
            isAccepted = ! queryResults.contains(targetName);
        }
        return isAccepted;
    }

    private void executeHttpQuery(String queryUrl) {
        BufferedReader in = null;
        int responseCode;
        final HttpRequest request = HttpRequest.newBuilder(URI.create(queryUrl))
                .header("Accept", "text/plain")
                .GET()
                .build();
        try {
            LOG.info("sending GET {}", queryUrl);
            final HttpResponse<InputStream> response =
                    HttpClientUtil.send(request, HttpResponse.BodyHandlers.ofInputStream());
            responseCode = response.statusCode();
            if (responseCode != HttpURLConnection.HTTP_OK) {
                response.body().close();
                throw new IOException(
                        "The request for '" + queryUrl +
                        "' failed with response code " + responseCode + ".");
            }

            in = new BufferedReader(
                    new InputStreamReader(response.body()));
            String inputLine;
            while ((inputLine = in.readLine()) != null) {
                this.queryResults.add(inputLine);
            }

        } catch (IOException e) {
            throw new IllegalArgumentException(
                    "Failed to submit filter request to '" + queryUrl +
                    "'.  Please verify the configured url is accurate and " +
                    "that the corresponding service is available.", e);
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException e) {
                    LOG.error("failed to close query input stream, " +
                              "ignoring error", e);
                }
            }
        }
    }

    /** The logger for this class. */
    private static final Logger LOG = org.apache.logging.log4j.LogManager.getLogger(QueryFilter.class);
}