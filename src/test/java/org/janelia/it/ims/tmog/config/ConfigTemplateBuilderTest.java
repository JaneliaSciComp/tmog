/*
 * Copyright (c) 2026 Howard Hughes Medical Institute.
 * All rights reserved.
 * Use is subject to Janelia Farm Research Campus Software Copyright 1.1
 * license terms (http://license.janelia.org/license/jfrc_copyright_1_1.html).
 */

package org.janelia.it.ims.tmog.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.Assert;
import org.junit.Test;

/**
 * Verifies that the committed lab configuration files match their templates.
 *
 * @author Eric Trautman
 */
public class ConfigTemplateBuilderTest {

    private static final String REBUILD_HINT =
            " - run 'mvn test-compile exec:java@build-config' to rebuild configs from templates";

    @Test
    public void testCommittedConfigsMatchTemplates()
            throws IOException {

        final Path resourcesDirectory = Paths.get("src/main/resources");
        final Map<String, String> configs =
                new ConfigTemplateBuilder(Paths.get("src/main/config-templates")).buildAll();

        Assert.assertFalse("no templates found", configs.isEmpty());

        for (final Map.Entry<String, String> entry : configs.entrySet()) {
            final Path committedPath = resourcesDirectory.resolve(entry.getKey());
            Assert.assertTrue(committedPath + " is missing" + REBUILD_HINT, Files.exists(committedPath));
            final String committed = new String(Files.readAllBytes(committedPath), StandardCharsets.UTF_8);
            final String built = entry.getValue();
            if (! built.equals(committed)) {
                Assert.fail(committedPath + " differs from its template starting at line " +
                            firstDifferentLine(built, committed) + REBUILD_HINT);
            }
        }

        final Set<String> untemplatedConfigs = new TreeSet<>();
        try (final DirectoryStream<Path> existing =
                     Files.newDirectoryStream(resourcesDirectory,
                                              ConfigTemplateBuilder.CONFIG_FILE_PREFIX + "*.xml")) {
            for (final Path configPath : existing) {
                if (! configs.containsKey(configPath.getFileName().toString())) {
                    untemplatedConfigs.add(configPath.toString());
                }
            }
        }
        Assert.assertTrue("configs without templates: " + untemplatedConfigs, untemplatedConfigs.isEmpty());
    }

    private static int firstDifferentLine(final String a,
                                          final String b) {
        final String[] aLines = a.split("\n", -1);
        final String[] bLines = b.split("\n", -1);
        final int n = Math.min(aLines.length, bLines.length);
        for (int i = 0; i < n; i++) {
            if (! aLines[i].equals(bLines[i])) {
                return i + 1;
            }
        }
        return n + 1;
    }
}
