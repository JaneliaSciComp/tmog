/*
 * Copyright 2010 Howard Hughes Medical Institute.
 * All rights reserved.
 * Use is subject to Janelia Farm Research Campus Software Copyright 1.1
 * license terms (http://license.janelia.org/license/jfrc_copyright_1_1.html).
 */

package org.janelia.it.utils.db;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.janelia.it.ims.tmog.plugin.ExternalSystemException;
import org.janelia.it.utils.security.StringEncrypter;

/**
 * This class provides common methods for data access objects.
 *
 * @author Eric Trautman
 */
public abstract class AbstractDao {

    /**
     * Name of the system property that identifies the directory containing database properties files.
     * When set, it overrides the configuration file based locations (see {@link #setConfigurationDirectory}).
     */
    public static final String PROPERTIES_DIRECTORY_PROPERTY = "tmog.db.properties.dir";

    /** Directory of the loaded configuration file (null until a file based configuration is loaded). */
    private static volatile File configurationDirectory = null;

    /**
     * Identifies the directory of the loaded configuration file.
     * Database properties files (e.g. sage.properties) are looked for in this directory
     * and then in its parent directory, so that they can be kept out of the application
     * (and out of directories that get replaced when configuration files are deployed).
     *
     * @param  directory  directory of the loaded configuration file.
     */
    public static void setConfigurationDirectory(File directory) {
        configurationDirectory = directory;
    }

    /**
     * The manager used to establish connections with the database.
     */
    private final DbManager dbManager;

    private final String dbConfigurationKey;

    /**
     * Constructs a dao using the default manager and configuration.
     *
     * @param  dbConfigurationKey  the key for loading database
     *                             configuration information.
     *
     * @throws ExternalSystemException
     *   if the database configuration information cannot be loaded.
     */
    public AbstractDao(String dbConfigurationKey) throws ExternalSystemException {
        Properties props = loadDatabaseProperties(dbConfigurationKey);
        this.dbManager = new DbManager(dbConfigurationKey, props);
        this.dbConfigurationKey = dbConfigurationKey;
    }

    public DbManager getDbManager() {
        return dbManager;
    }

    public String getDbConfigurationKey() {
        return dbConfigurationKey;
    }

    /**
     * Verifies that a connection to the database can be established.
     *
     * @throws org.janelia.it.ims.tmog.plugin.ExternalSystemException
     *   if a connection to the database can not be established.
     */
    public void checkAvailability() throws ExternalSystemException {
        Connection connection = null;
        try {
            connection = dbManager.getConnection();
        } catch (DbConfigException e) {
            throw new ExternalSystemException(e.getMessage(), e);
        } finally {
            DbManager.closeResources(null, null, connection, LOG);
        }
    }

    /**
     * @param  dbConfigurationKey  the key for loading database configuration information.
     *
     * @return the database properties file for the specified key.
     *
     * @throws ExternalSystemException
     *   if the file cannot be found.
     */
    public static File findPropertiesFile(String dbConfigurationKey)
            throws ExternalSystemException {

        final String fileName = dbConfigurationKey + ".properties";

        final List<File> candidates = new ArrayList<>();
        final String overrideDirectory = System.getProperty(PROPERTIES_DIRECTORY_PROPERTY);
        if (overrideDirectory != null) {
            candidates.add(new File(overrideDirectory, fileName));
        } else if (configurationDirectory != null) {
            candidates.add(new File(configurationDirectory, fileName));
            final File parentDirectory = configurationDirectory.getParentFile();
            if (parentDirectory != null) {
                candidates.add(new File(parentDirectory, fileName));
            }
        }

        for (final File candidate : candidates) {
            if (candidate.isFile()) {
                return candidate;
            }
        }

        final String searched = candidates.isEmpty() ? "" : "  Looked for " + candidates + ".";
        throw new ExternalSystemException(
                "Cannot find the " + dbConfigurationKey + " database settings file " + fileName + "." + searched +
                "  Put " + fileName + " in the configuration file's directory (or its parent directory), " +
                "or start tmog with -D" + PROPERTIES_DIRECTORY_PROPERTY + "=<directory containing " + fileName + ">.");
    }

    /**
     * Utility to load database properties from the file found by {@link #findPropertiesFile}.
     *
     * @param  dbConfigurationKey  the key for loading database
     *                             configuration information.
     *
     * @return populated database properties object.
     *
     * @throws ExternalSystemException
     *   if the load fails.
     */
    public static Properties loadDatabaseProperties(String dbConfigurationKey)
            throws ExternalSystemException {
        final File propertiesFile = findPropertiesFile(dbConfigurationKey);
        final Properties props = new Properties();
        try (final InputStream dbIn = new FileInputStream(propertiesFile)) {
            props.load(dbIn);
        } catch (Exception e) {
            throw new ExternalSystemException(
                    "Failed to load " + dbConfigurationKey +
                    " configuration properties from " + propertiesFile.getAbsolutePath() + ".",
                    e);
        }
        LOG.info("loadDatabaseProperties: loaded {} properties from {}", dbConfigurationKey, propertiesFile);

        String passwordKey = "db." + dbConfigurationKey + ".password";
        String encryptedPassword = props.getProperty(passwordKey);
        if ((encryptedPassword != null) && (! encryptedPassword.isEmpty())) {
            try {
                StringEncrypter encrypter =
                        new StringEncrypter(
                                StringEncrypter.DES_ENCRYPTION_SCHEME,
                                StringEncrypter.DEFAULT_ENCRYPTION_KEY);
                String clearPassword = encrypter.decrypt(encryptedPassword);
                props.put(passwordKey, clearPassword);
            } catch (Exception e) {
                throw new ExternalSystemException(
                        "Failed to decrypt " + dbConfigurationKey +
                        " password.", e);
            }
        }

        return props;
    }

    /** The logger for this class. */
    private static final Logger LOG = LogManager.getLogger(AbstractDao.class);

}