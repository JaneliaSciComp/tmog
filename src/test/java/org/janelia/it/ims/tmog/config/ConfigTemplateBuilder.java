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
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds the lab configuration files (transmogrifier_config_[name].xml) from the
 * templates in src/main/config-templates.
 *
 * <p>Each template line of the form
 * <pre>
 *   &#64;include [fragment path] [name=value ...]&#64;
 * </pre>
 * is replaced with the contents of the fragment file (path relative to the template
 * fragment directory).  Tokens of the form &#64;name&#64; within the fragment are replaced with:
 * <ul>
 *   <li>the value of a matching name=value parameter,</li>
 *   <li>for sage-data-default: an empty string by default,
 *       a SAGE plugin default when sage-default-family=[family] is specified, or
 *       a static default when static-default=[value] is specified,</li>
 *   <li>for is-shareable: true by default, false when sage-default-family is specified.</li>
 * </ul>
 * Replaced values are not scanned again for tokens.
 * Any unresolved token or unused parameter is an error.</p>
 *
 * <p>Run with: mvn test-compile exec:java@build-config</p>
 *
 * @author Eric Trautman
 */
public class ConfigTemplateBuilder {

    public static final String CONFIG_FILE_PREFIX = "transmogrifier_config_";

    private static final Pattern INCLUDE_PATTERN = Pattern.compile("@include ([^@\\n]+)@");
    private static final Pattern TOKEN_PATTERN = Pattern.compile("@([A-Za-z0-9_.-]+)@");

    private static final String SAGE_DATA_DEFAULT = "sage-data-default";
    private static final String IS_SHAREABLE = "is-shareable";
    private static final String SAGE_DEFAULT_FAMILY = "sage-default-family";
    private static final String STATIC_DEFAULT = "static-default";
    private static final String SAGE_DATA_DEFAULT_FRAGMENT = "plugin/sage-data-default.xml";

    private final Path templateDirectory;
    private final Path fragmentDirectory;

    public ConfigTemplateBuilder(final Path templateDirectory) {
        this.templateDirectory = templateDirectory;
        this.fragmentDirectory = templateDirectory.resolve("fragment");
    }

    /**
     * @return map of config file name to config content for every template, sorted by file name.
     */
    public Map<String, String> buildAll()
            throws IOException {
        final Map<String, String> configs = new TreeMap<>();
        try (final DirectoryStream<Path> templates = Files.newDirectoryStream(templateDirectory, "*.xml")) {
            for (final Path template : templates) {
                configs.put(CONFIG_FILE_PREFIX + template.getFileName(), build(template));
            }
        }
        return configs;
    }

    /**
     * @return config content for the specified template.
     */
    public String build(final Path template)
            throws IOException {
        final String where = template.getFileName().toString();
        final Matcher m = INCLUDE_PATTERN.matcher(read(template));
        final StringBuffer sb = new StringBuffer();
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement(include(m.group(1), where)));
        }
        m.appendTail(sb);

        final String config = sb.toString();
        final int atIndex = config.indexOf('@');
        if (atIndex > -1) {
            throw new IllegalArgumentException(
                    where + ": unexpected '@' (bad include?) near: " +
                    config.substring(atIndex, Math.min(config.length(), atIndex + 60)));
        }
        return config;
    }

    private String include(final String spec,
                           final String where)
            throws IOException {

        final String[] words = spec.trim().split("\\s+");
        final String fragmentPath = words[0];
        final String includeWhere = where + ": @include " + spec + "@";

        final Map<String, String> tokens = new HashMap<>();
        tokens.put(SAGE_DATA_DEFAULT, "");
        tokens.put(IS_SHAREABLE, "true");

        final Set<String> requiredTokens = new HashSet<>();
        for (int i = 1; i < words.length; i++) {
            final int eq = words[i].indexOf('=');
            if (eq < 1) {
                throw new IllegalArgumentException(includeWhere + ": parameter '" + words[i] +
                                                   "' is not name=value");
            }
            final String name = words[i].substring(0, eq);
            final String value = words[i].substring(eq + 1);
            if (SAGE_DEFAULT_FAMILY.equals(name)) {
                tokens.put(SAGE_DATA_DEFAULT, buildSageDataDefault(value, fragmentPath));
                tokens.put(IS_SHAREABLE, "false");
                requiredTokens.add(SAGE_DATA_DEFAULT);
            } else if (STATIC_DEFAULT.equals(name)) {
                tokens.put(SAGE_DATA_DEFAULT, "\n                <staticDefault value=\"" + value + "\"/>");
                requiredTokens.add(SAGE_DATA_DEFAULT);
            } else {
                tokens.put(name, value);
                requiredTokens.add(name);
            }
        }

        return fill(read(fragmentDirectory.resolve(fragmentPath)), tokens, requiredTokens, includeWhere);
    }

    private String buildSageDataDefault(final String family,
                                        final String fragmentPath)
            throws IOException {
        // the SAGE image property name is the field fragment's base name (e.g. field/line.xml -> line)
        final String fileName = Paths.get(fragmentPath).getFileName().toString();
        final String imageProperty = fileName.endsWith(".xml") ?
                                     fileName.substring(0, fileName.length() - 4) : fileName;
        final Map<String, String> tokens = new HashMap<>();
        tokens.put("family", family);
        tokens.put("image_property", imageProperty);
        return fill(read(fragmentDirectory.resolve(SAGE_DATA_DEFAULT_FRAGMENT)),
                    tokens, tokens.keySet(), SAGE_DATA_DEFAULT_FRAGMENT);
    }

    private static String fill(final String content,
                               final Map<String, String> tokens,
                               final Set<String> requiredTokens,
                               final String where) {
        final Set<String> usedTokens = new HashSet<>();
        final Matcher m = TOKEN_PATTERN.matcher(content);
        final StringBuffer sb = new StringBuffer();
        while (m.find()) {
            final String name = m.group(1);
            final String value = tokens.get(name);
            if (value == null) {
                throw new IllegalArgumentException(where + ": no value for token @" + name + "@");
            }
            usedTokens.add(name);
            m.appendReplacement(sb, Matcher.quoteReplacement(value));
        }
        m.appendTail(sb);

        final Set<String> unusedTokens = new HashSet<>(requiredTokens);
        unusedTokens.removeAll(usedTokens);
        if (! unusedTokens.isEmpty()) {
            throw new IllegalArgumentException(where + ": fragment does not use " + unusedTokens);
        }
        return sb.toString();
    }

    private static String read(final Path path)
            throws IOException {
        if (! Files.isRegularFile(path)) {
            throw new IllegalArgumentException("missing file " + path);
        }
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    /**
     * Writes a config file to the output directory for every template.
     *
     * @param  args  [template directory] [output directory]
     */
    public static void main(final String[] args)
            throws IOException {

        if (args.length != 2) {
            throw new IllegalArgumentException(
                    "USAGE: java " + ConfigTemplateBuilder.class.getName() +
                    " <template directory> <output directory>");
        }

        final Path outputDirectory = Paths.get(args[1]);
        final Map<String, String> configs = new ConfigTemplateBuilder(Paths.get(args[0])).buildAll();

        for (final Map.Entry<String, String> entry : configs.entrySet()) {
            final Path configPath = outputDirectory.resolve(entry.getKey());
            Files.write(configPath, entry.getValue().getBytes(StandardCharsets.UTF_8));
            System.out.println("wrote " + configPath);
        }

        try (final DirectoryStream<Path> existing =
                     Files.newDirectoryStream(outputDirectory, CONFIG_FILE_PREFIX + "*.xml")) {
            for (final Path configPath : existing) {
                if (! configs.containsKey(configPath.getFileName().toString())) {
                    System.out.println("WARNING: no template for " + configPath);
                }
            }
        }
    }
}
