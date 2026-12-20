# Build and Deployment Instructions

### Install Git, Java, and Maven

1. Install Git: [https://www.atlassian.com/git/tutorials/install-git](https://www.atlassian.com/git/tutorials/install-git)
2. Install a Java 8 (or later) JDK, e.g. from [https://adoptium.net/](https://adoptium.net/).
3. Install Maven version 3.6.3 or later: [https://maven.apache.org/install.html](https://maven.apache.org/install.html)


### Retrieve Source Code

```bash
git clone https://github.com/JaneliaSciComp/tmog.git
cd tmog
```


### Build and Test Locally

The application is built with Maven from the base directory of the repository
(see [pom.xml](pom.xml) for details).

```bash
mvn clean package

# creates:
#   target/tmog-<version>.jar        tmog classes only
#   target/tmog-<version>-dev.jar    runnable, with all dependencies and the development SAGE settings
#   target/tmog-<version>-prod.jar   runnable, with the production SAGE settings and syslog logging
```

The prod jar is only built when `~/ssl/code-cert/2018/sage.properties` exists
(it provides the production `db.sage.url`, `db.sage.username`, and `db.sage.password`).

Some tests connect to the SAGE development database and to Janelia web services,
so they need access to the Janelia network.  Use `mvn clean package -DskipTests` to build without them.

### Launch Application

```bash
java -jar target/tmog-<version>-dev.jar [config.xml]
```

Without a config file argument (or with `select_config`), you are asked to choose one.

### Regenerate Configuration Files

The lab configuration files `src/main/resources/transmogrifier_config_*.xml` are generated from
the templates in `src/main/resources/template`:

```bash
mvn antrun:run@build-config
```
