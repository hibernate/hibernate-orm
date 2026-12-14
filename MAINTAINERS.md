Guide for maintainers of Hibernate ORM
====

This guide is intended for maintainers of Hibernate ORM,
i.e. anybody with direct push access to the git repository.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md).

## Classification and compatibility tooling

See the [Classification Tooling Guide](classification-tooling.adoc) for the repository tasks which generate and validate API, SPI, and internal classifications, validate provider boundaries, and analyze API and SPI migration compatibility.

Maintainers own compatibility-baseline selection and activation of the explicit compatibility checks in CI. API compatibility is evaluated within a major version, while SPI compatibility is evaluated within an `X.Y` release family. Release maintainers are also responsible for publishing the family classification metadata and its checksum through the documented release workflow.

## <a id="ci"></a> Continuous integration

Continuous integration is split across two platforms:

* GitHub Actions at https://github.com/hibernate/hibernate-orm/actions
* a self-hosted Jenkins instance at https://ci.hibernate.org.

### Tips

The Hibernate ORM build can use mirrors instead of public repositories.
The mirror configuration is in `gradle/mirror.gradle`, auto-activated from `settings.gradle`.
Each mirror is activated independently when its `MIRROR_*_URL` property is set.

Supported mirrors (each with `_URL`, `_USERNAME`, `_PASSWORD`, `_FALLBACK` suffixes):

| Prefix                            | Repository              |
|-----------------------------------|-------------------------|
| `MIRROR_MAVEN_CENTRAL`            | Maven Central           |
| `MIRROR_MAVEN_CENTRAL_SNAPSHOTS`  | Central Portal Snapshots|
| `MIRROR_GRADLE_PLUGIN_PORTAL`     | Gradle Plugin Portal    |

For example, to mirror Maven Central set `MIRROR_MAVEN_CENTRAL_URL` via any of
(in order of precedence):
* System property: `-DMIRROR_MAVEN_CENTRAL_URL=<url>`
* Environment variable: `MIRROR_MAVEN_CENTRAL_URL=<url>`

Optional properties (same resolution order per mirror):
* `*_USERNAME` / `*_PASSWORD` -- mirror credentials
* `*_FALLBACK` -- set to `true` to also keep the original repo as a fallback

Note: Gradle project properties (`-P`) are not supported because they don't
propagate to included builds (`local-build-plugins`).

To pick up locally built dependencies (e.g. a local Jakarta Persistence build),
pass `-DenableMavenLocalRepo=true` to the `gradle` command.
This adds `mavenLocal()` as a repository, which is disabled by default
to ensure reproducible builds on CI.

### GitHub Actions workflows

[CI](.github/workflows/ci.yml) runs on pull requests targeting 8.0 and on feature branch pushes.
The [reusable build](.github/workflows/build.yml) compiles once, then runs database tests,
checks and documentation in parallel. Regular jobs use the [shared runner properties](https://github.com/hibernate/.github/blob/main/README.md#ci-runner-selection)
and the [shared CI credentials action](https://github.com/hibernate/.github/tree/main/actions/load-ci-credentials).
Oracle Test Pilot uses its dedicated runners. Formatting and the PostgreSQL Persistence TCK
have separate checks. Java 25 is the default and Java 17 is the baseline for compilation and tests.
Use the labels `tidb`, `informix`, `jdk-21`, or `jdk-28` to request extra environments
on a PR. The `jdk` label selects both additional JDKs.

The dispatcher on the default branch queues [Nightly](.github/workflows/nightly.yml) on 8.0.
Each nightly calls [classification validation](.github/workflows/classification-validation.yml).
Nightly runs Informix, JDK 21 and JDK 28 on GitHub-hosted runners and requests a reproducibility check.
Sunday through Friday the default-branch dispatcher selects branches with commits in the past
24 hours. Saturday and manual runs bypass branch selection by age.

#### Onboarding a branch to nightly CI

* On `main`, add the branch name to `env.NIGHTLY_BRANCHES` at the top of
  `.github/workflows/nightly-dispatch.yml` once its nightly matrix is ready.

[Quarkus compatibility](.github/workflows/quarkus.yml) tests this checkout against Quarkus 4.0.
Select **Run Quarkus compatibility tests** when dispatching CI, or apply the `quarkus` label
before the next PR build. It runs one JVM suite and six native suites covering the ORM integrations.
Set the repository custom property `RUNNER_QUARKUS` to select the runner for preparation and all seven test jobs. It defaults to `ubuntu-latest`.

### Jenkins pipeline

The [Jenkinsfile](Jenkinsfile) covers s390x and the label-triggered CockroachDB, HANA Cloud,
and Sybase jConnect jobs. The regular Sybase job on GitHub Actions uses the branch's jTDS profile.

### Publishing workflow

Use [Publish release or snapshot](https://github.com/hibernate/hibernate-orm/actions/workflows/publish.yml)
to request a release, dry run, or snapshot. The project workflow submits the request
and links to its deployment status. That status links to the publishing run in
`hibernate/.github`. Scheduled releases and snapshots also start here and appear in the
project's Actions history.

See [Releasing](#releasing) for the maintainer steps and the
[shared publishing guide](https://github.com/hibernate/.github/blob/main/PUBLISHING.md)
for the workflow design and App setup.

## <a id="releasing"></a> Releasing

### Where is the information

If you're looking for information about how releases are implemented technically, see [release/README.adoc](release/README.adoc).

If you're looking for information about how to release Hibernate ORM, read on.

### Automated releases

On maintenance branches opted in to the
[shared publishing configuration](https://github.com/hibernate/.github/blob/main/project-config.yml),
the schedule in `hibernate/.github` runs micro releases on weekends when commits starting
with `[HHH-` or `HHH-` have been pushed since the last release.

Make sure to assign fix versions properly in Jira when merging pull requests.
No announcements are expected for these releases.

The nightly snapshot schedule in `hibernate/.github` selects recently updated branches.
Maintainers can also request a snapshot manually for a configured branch.

### Manual releases

Use a manual release for `main`, for branches outside the release schedule,
or when a release needs to go out before the next scheduled run.

#### Preparing the release

In any case, before the release:

* Check that everything has been pushed to the upstream repository.
* Check that the [CI jobs](#ci) for the branch you want to release are green:
  * Check the [main CI workflow](https://github.com/hibernate/hibernate-orm/actions/workflows/ci.yml).
  * Check the [nightly CI workflow](https://github.com/hibernate/hibernate-orm/actions/workflows/nightly.yml).
    In particular to make sure that the build is reproducible.
* Check Jira [Releases](https://hibernate.atlassian.net/projects/HHH?selectedItem=com.atlassian.jira.jira-projects-plugin%3Arelease-page):
  * Check that the release you are about to publish exists in Jira.
  * Remove the fix version for anything rejected, etc.
  * Move unresolved issues to another version
  * Check there are no resolved/closed issues in the corresponding "work-in-progress version"
    (e.g. `6.6`, `6.6-next`, ... naming convention may vary);
    if there are, you might want to assign them to your release.
* Pull all upstream changes and perform `./gradlew releasePrepare` locally.

**If it's the first `Alpha`/`Beta` of a new major or minor release**, before the release:

* Reset the migration guide to include only information relevant to the new major or minor.

**If it's a `.CR` or `.Final` release**, before the release:

* Check that the [migration guide](documentation/src/main/asciidoc/migration/index.adoc) is up to date.
  In particular, check the git history for API/SPI changes
  and document them in the migration guide.

#### Performing the release

You need Maintain or Admin access to Hibernate ORM.

1. Open [Publish release or snapshot](https://github.com/hibernate/hibernate-orm/actions/workflows/publish.yml)
   and click **Run workflow**. Select the target in GitHub’s **Branch** dropdown.
2. Choose **Release**. Select **Dry run** for a rehearsal.
   Supply the release version for `main` or a first release of a series.
   You can leave it blank for a patch release on its matching numbered branch.
   Add release highlights if needed.
3. Open the request from the project's run summary and follow the link in
   the deployment status to the publishing run in `hibernate/.github`.

The release workflow updates the changelog and README and runs Jira release
automation. Leave those updates to the workflow.

To publish a snapshot, choose **Snapshot**, select the target branch, and leave
the version and highlights empty.

If a release fails after pushing its tag, keep the tag and check which
destinations received the release before retrying. Follow the
[shared recovery instructions](https://github.com/hibernate/.github/blob/main/PUBLISHING.md#release-recovery).

After the job succeeds:

* Update [hibernate.org](https://github.com/hibernate/hibernate.org) as necessary:
  * If it is a new major or minor release (new "series"):
    * Add a `_data/projects/orm/releases/<series>/series.yml` file,
      a `orm/releases/<series>/index.adoc` file, and a `orm/documentation/<series>/index.adoc` file.
      Generally these files can be copied from previous series.
    * If this new series is to support a new JPA release, also be sure to update `orm/releases/index.adoc`
    * Adjust the release file in `_data/projects/orm/releases` that was created automatically by the release job:
      use a meaningful summary, if relevant, and set `announcement_url` to the blog post, if any.
    * None of the above is necessary for maintenance (micro) releases.
  * Depending on which series you want to have displayed,
    make sure to adjust the `status`/`displayed` attributes of the `series.yml` file of the old series.
  * Push to the production branch.
* Check that the artifacts are available on Maven Central:
  https://central.sonatype.com/artifact/org.hibernate.orm/hibernate-core.
  They should appear after a few minutes, sometimes a few hours.
* Make sure a GitHub release got created and that everything looks ok.


#### Announcing the release

If it is an `Alpha`, `Beta`, `CR` or first `Final` (`x.y.0.Final`) release, announce it:

* Blog about release on [in.relation.to](https://github.com/hibernate/in.relation.to).
  Make sure to use the tags "Hibernate ORM" and "Releases" for the blog entry.
* Send an email to `hibernate-announce@lists.jboss.org` and CC `hibernate-dev@lists.jboss.org`.
* Tweet about the release via the `@Hibernate` account.
* Announce it anywhere else you wish (BlueSky, etc).

#### Updating depending projects

If you just released the latest stable, you will need to update other projects:

* Approve and merge automatic updates that dependabot will send (it might take ~24h):
  * In the [test case templates](https://github.com/hibernate/hibernate-test-case-templates/tree/master/orm).
  * In the [demos](https://github.com/hibernate/hibernate-demos/tree/master/hibernate-orm).
* **If it's a `.Final` release**, upgrade the Hibernate ORM dependency manually:
  * In the [Quarkus BOM](https://github.com/quarkusio/quarkus/blob/main/bom/application/pom.xml).
  * In any other relevant project.

#### Updating Hibernate ORM

In any case:

* Reset [release_notes.md](release_notes.md).

**If it is a new major or minor release**:

* Reset the migration guide on the `main` branch if you forgot about it when preparing the release.
* Create a maintenance branch for the previous series, if necessary; see [branching](branching.adoc).


### Setting up the maintenance branch

Once the release series (e.g. 7.3) is branched out and goes into maintenance mode make sure to:
* Keep [publish.yml](.github/workflows/publish.yml) on the branch and configure its JDK in the
  [shared publishing configuration](https://github.com/hibernate/.github/blob/main/project-config.yml).
  To enable automated releases, set `release.scheduled: true` under that branch in the shared config.
* Keep the branch-local nightly workflow in sync with the dispatcher on the default branch.
* Update GitHub workflows:
  - For [ci.yml](.github/workflows/ci.yml)
    + remove the branch push triggers (`on.pushbranches`)
    + update branch in the pull request triggers
* Set the downstream Quarkus series and its build JDK in the `quarkus` job in [ci.yml](.github/workflows/ci.yml) when Quarkus adopts this ORM series.
* Enable Hibernate Search dependency update job
  - In [Jenkinsfile](Jenkinsfile) add an execution just before the `parallel(executions)`:
  ```groovy
    executions.put('Hibernate Search Update Dependency', {
        build job: '/hibernate-search-dependency-update/{HIBERNATE_SEARCH_VERSION}', propagate: true, parameters: [string(name: 'UPDATE_JOB', value: 'orm{HIBERNATE_ORM_VERSION}'), string(name: 'ORM_REPOSITORY', value: helper.scmSource.remoteUrl), string(name: 'ORM_PULL_REQUEST_ID', value: helper.scmSource.pullRequest.id)]
    })
  ```
  - In this example above, replace `{HIBERNATE_SEARCH_VERSION}` and `{HIBERNATE_ORM_VERSION}` with actual release series, e.g. `8.3`/`7.3` 
* Update main build [Jenkinsfile](Jenkinsfile) (for the branch)
  - Stop running this build for pushes to the branch
