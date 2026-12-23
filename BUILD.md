# Build and Deployment Instructions

### Install Git, Java, and Maven

1. Install Git: [https://www.atlassian.com/git/tutorials/install-git](https://www.atlassian.com/git/tutorials/install-git)
2. Install a Java 21 JDK, e.g. from [https://adoptium.net/](https://adoptium.net/).
   With [SDKMAN!](https://sdkman.io/), run `sdk env install` in the repository to get the version listed in `.sdkmanrc`.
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
#   target/tmog-<version>-dev.jar    runnable, with all dependencies (and no database credentials)
```

Some tests connect to the SAGE development database and to Janelia web services,
so they need access to the Janelia network.  Use `mvn clean package -DskipTests` to build without them.

### Database Settings

The SAGE database settings (url, username, encrypted password) are kept out of the jar and the
git repository.  tmog reads them from a `sage.properties` file in the directory of the config file
it opens, or in that directory's parent.  Starting tmog with `-Dtmog.db.properties.dir=<directory>`
overrides that location.  If no file is found, the SAGE plugins report an error when they start.
A `log4j2.xml` found in the same places replaces the logging configuration in the jar.

For development, create `src/main/resources/sage.properties` (ignored by git) from
[sage.properties.template](src/packaging/deploy-config/sage.properties.template) with the
development database settings.  The configs in `src/main/resources` find it there, and the tests
read it through the `tmog.db.properties.dir` setting in [pom.xml](pom.xml).

### Launch Application

```bash
java -jar target/tmog-<version>-dev.jar [config.xml]
```

Without a config file argument (or with `select_config`), you are asked to choose one.

### Package and Deploy

Users run tmog from app images (the application plus a bundled Java runtime, so no Java install is needed)
on the shared drive.  The images are built with `jpackage` by the [app images](.github/workflows/app-images.yml)
GitHub Actions workflow, which runs on macOS (Apple Silicon) and Windows because `jpackage` can only build
for the platform it runs on.  The workflow runs for pull requests, `v*` tags, and on demand
(Actions tab → app images → Run workflow).

The images contain no database credentials, so they are deployed as built:

```bash
# test deploy: lists the recent 2027-revamp runs, asks which one to deploy (default: the latest successful one),
# and deploys it to the default root (/groups/scicompsoft/home/trautmane/tmog/2027)
src/packaging/deploy-app-images.sh

# production deploy of a specific run (find run ids with: gh run list --repo JaneliaSciComp/tmog --workflow app-images.yml)
src/packaging/deploy-app-images.sh --run-id <run-id> \
    --deploy-root /groups/flylight/flylight/tmog --deploy-root /groups/projtechres/projtechres/tmog
```

The script asks for confirmation, then copies the images to `<deploy-root>/deploy/app/<date>` on
the deploy host (`DEPLOY_HOST` in the script) and points the relative link
`<deploy-root>/deploy/app/current` at it.  Older dated copies are kept, so rolling back is
`ln -sfn <older-date> current.new && mv -Tf current.new current` in `deploy/app`:

```
<deploy-root>/deploy/app/current/mac/tmog.app         (started by the per-config Mac launchers)
<deploy-root>/deploy/app/current/windows/tmog.exe
```

The production database settings and logging configuration are deployed by hand, once, next to the
deployed config files (in the config directory or its parent, which is not replaced when configs are deployed):

```
<deploy-root>/deploy/config/sage.properties    production settings, see sage.properties.template; readable by tmog users only
<deploy-root>/deploy/config/log4j2.xml         copy of src/packaging/deploy-config/log4j2.xml (adds syslog logging)
```

### Deploy Config Files

Edit the `deployConfig` calls at the bottom of `src/packaging/deploy-configs.sh`, then run it.
It copies config files from `src/main/resources` to `<deploy-root>/deploy/config/<date>` and, when config names
are given, replaces `<deploy-root>/deploy/config/current` with them.

`src/packaging/deploy-tmog-configs.sh` runs on the server (a copy lives in `/groups/scicompsoft/home/trautmane/bin`).
It copies the flylight and projtechres configs from a dated directory under the central
`/groups/scicompsoft/home/trautmane/tmog` root to `/groups/flylight/flylight/tmog/config`.
Configs opened from there find `sage.properties` and `log4j2.xml` in that `config` directory or in
`/groups/flylight/flylight/tmog`, not in `deploy/config`.

### Mac Launchers

`src/packaging/mac-launcher/tmog_flylight_flip.app` is an Automator application that runs
`open <deploy-dir>/app/current/mac/tmog.app --args <deploy-dir>/config/current/transmogrifier_config_<config>.xml`
with `DEPLOY_DIR=/Volumes/flylight/tmog/deploy` and `CONFIG=flylight_flip`.
To make a launcher for another config or lab, copy it, open the copy in Automator, and change those two values.

### Try an Image Locally

To try an image locally without the workflow, build one for your own platform:

```bash
src/packaging/build-app-image.sh target/tmog-<version>-dev.jar target/app-image
open target/app-image/image/tmog.app --args "$PWD/src/main/resources/transmogrifier_config.xml"
```

### Regenerate Configuration Files

The lab configuration files `src/main/resources/transmogrifier_config_*.xml` are generated from
the templates in `src/main/config-templates`. After editing a template or fragment, regenerate the
configs and commit both:

```bash
mvn test-compile exec:java@build-config
```

Each template `src/main/config-templates/<name>.xml` becomes `transmogrifier_config_<name>.xml`.
A template line of the form `@include <fragment path> [name=value ...]@` is replaced with the
contents of that file under `src/main/config-templates/fragment`, with any `@name@` tokens in the
fragment replaced:

| Include parameter | Effect |
|---|---|
| `name=value` | replaces `@name@` in the fragment |
| `sage-default-family=<family>` | field default from SAGE for that image family (`@is-shareable@` becomes `false`) |
| `static-default=<value>` | field default is the fixed value |

Without a default parameter, `@sage-data-default@` is removed and `@is-shareable@` becomes `true`.
An unresolved token or an unused parameter is an error.

`ConfigTemplateBuilderTest` fails the build when a committed config does not match its template.
