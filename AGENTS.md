# Repository instructions

These instructions apply to work in this repository. Apply source conventions
to newly added or changed portions of code; avoid unrelated cleanup elsewhere.

## Git

- Read-only work does not require a feature branch or a branch switch.
- For repository modifications, work on a dedicated feature branch; reuse the
  current branch if it is already appropriate for the task. Never commit directly
  to `main` or maintenance branches. Create new feature branches from the specified
  destination branch,
  defaulting to `main`. For backports, branch from the destination maintenance
  branch.
- When backporting or moving committed changes between branches, use
  `git cherry-pick`. Resolve conflicts through cherry-pick where practical. If
  adapting the change requires substantial reimplementation, explain why
  cherry-pick is impractical before using another approach. For uncommitted
  changes, preserve the work and explain the proposed transfer method before
  proceeding.

## Jira

- The project Jira is at https://hibernate.atlassian.net (project key: `HHH`).
- For work that depends on an issue's contents, read all available issue fields
  and every page of comments using Atlassian MCP. Inspect attachments and linked
  issues when relevant to understanding or reproducing the issue. If MCP is
  unavailable or report content cannot be retrieved, explain what is missing and
  request access or the missing content before proceeding with issue-dependent
  work. Independent work may continue.
- Reuse previously retrieved issue evidence while its assumptions remain valid.
  Refresh it when changes to the issue or task could affect the conclusions.
  Merely using an already-established Jira key for an otherwise authorized Git
  operation does not require retrieving the issue again.
- When the Atlassian MCP server is configured with API token auth, use
  `https://hibernate.atlassian.net` as the `cloudId` and do not call
  `getAccessibleAtlassianResources`: it returns empty results in that setup.
- Commit messages must start with the Jira key they reference
  (e.g. `HHH-12345 Fix something`).
- Do not invent Jira keys. Commits without a Jira issue are a rare exception:
  ask for the appropriate key or an explicit exception before committing.

## Code style

The authoritative formatting reference is the in-tree IntelliJ code style
config at `.idea/codeStyles/Project.xml`. Read it when generating or editing
code to match the project's formatting conventions (wrapping, spacing,
indentation, brace placement, etc.).

Explicit formatting rules in this file take precedence over the IntelliJ XML
where they differ. Otherwise, follow the XML.

Spotless does not apply the IntelliJ style. For Java sources, it applies the
license header from `shared/config/spotless/license.java`, removes unused
imports, converts leading spaces to tabs, trims trailing whitespace, and
ensures a final newline. It runs automatically before
`compileJava`, so expect compilation to rewrite sources that violate those
rules.

`./gradlew formatChecks` is the check CI runs. Besides Spotless, it rejects in
`src/main/java`:

- `else`, `catch`, or `finally` on the same line as the preceding `}`
- lowercase `l` suffixes on long literals
- `equals` without `hashCode`, or the reverse
- imports from `sun`, `java.awt`, or `org.slf4j`

Rules that override or supplement the XML:

- Prefer imported names instead of fully qualified names. Use fully qualified
  names when imports would collide.
- Use Markdown Javadoc format for new Java files and for any other Java files
  not currently using legacy Javadoc syntax. When adding or editing Javadoc in
  a file using legacy Javadoc syntax, preserve that style. If a file mixes
  both, match the enclosing declaration.
- Preserve file license headers on this branch and include the appropriate
  header in newly created source files, following the conventions for that file
  type. For Java files, use `shared/config/spotless/license.java`; Spotless
  applies this header as part of Java formatting.
- Always use `var` where appropriate and where it does not reduce readability.
- Never use wildcard imports, including static wildcard imports. Import
  individual types and static members explicitly.
- Never use non-ASCII characters in code, comments, or Javadoc. Use plain ASCII
  alternatives: a single hyphen `-` instead of em/en dashes, straight quotes `"`
  instead of smart quotes, etc. Necessary non-ASCII test data is exempt.
- When method call parameters or declarations need to be wrapped, use chop down
  style: each parameter on its own line, with a newline after the opening
  parenthesis and before the closing parenthesis.

## Testing

- Before creating a new test, check for an existing similar test case and expand
  on it when appropriate.
- Use Hibernate's testing extensions, such as `@DomainModel`, `@SessionFactory`,
  and `@ServiceRegistry`, as appropriate to the test's needs. Plain unit tests
  do not require these extensions.
- Add `@Jira("https://hibernate.atlassian.net/browse/HHH-12345")` to new or
  modified tests associated with a Jira issue. Existing tests that use
  alternative annotations with only the Jira key do not need to be modified.
  Prefer method-level annotation. If work is explicitly authorized without an
  issue, omit the annotation rather than inventing a key.
- Use `@FailureExpected` only for tests demonstrating a known, unresolved
  failure, and provide a meaningful reason.
- Try to create the necessary test data in a `@BeforeAll` method to separate it
  from the test logic itself. A `@BeforeEach` method is also acceptable when
  needing to restore initial state for each test method. Exception: when the
  test itself is about creating the data.
- All tests should clean up after themselves. Data can be deleted with an
  `@AfterAll` method that invokes `SessionFactoryScope.dropData()`.
- Each test must start with its required state. When using per-test setup,
  provide isolation through rollback, `@AfterEach`, or setup-time cleanup as
  appropriate. End-of-class cleanup alone may not provide that isolation.
- All tests should define their mapping model in static inner classes unless
  using the standard models from `hibernate-testing` or the behavior under test
  requires another arrangement, such as top-level classes or XML mappings.
- All test entities should have explicit names (i.e. `@Entity(name="...")`),
  unless the behavior under test requires implicit entity naming.
- Test entities should never use identifiers with an explicit `IDENTITY`
  generation strategy unless that is specifically what the test is verifying.
  Even then, such tests should be restricted to dialects with identity column
  support.
- Tests which verify dialect-specific features should not use `instanceof` or
  `getClass()` checks. Instead, rely on the `@RequiresDialect` or
  `@RequiresDialectFeature` annotations.

## Verification

- Before running compilation or tests, obtain explicit authorization for the
  proposed scope unless the user has already authorized it. This also applies
  to formatting tasks that trigger compilation. Account for compilation cost,
  especially for `hibernate-core` tests, when proposing the scope. Authorization
  covers that scope for the logical task, including necessary reruns and
  continuations across chats. Carry the approved scope forward in handoffs; a new
  chat alone does not require renewed authorization. Ask again before materially
  expanding the scope. If authorization is pending, report the affected verification
  as incomplete. Formatting that does not trigger
  compilation, including `spotlessApply` and `formatChecks`, does not require
  this authorization.
- When requesting authorization, identify the compilation tasks, test selection,
  affected modules, and database configurations, including prerequisite
  compilation. Do not treat authorization to edit code as authorization to
  compile or run tests.
- Behavioral changes, including improvements, new features, and bug fixes, must
  be accompanied by tests that validate correct behavior. Extending an existing
  test satisfies this requirement. For documentation, formatting, and other
  nonbehavioral changes, perform verification appropriate to the change.
- Run tests appropriate to the behavior and risks of the change. Preserve
  regression coverage, negative cases, and relevant database-specific checks.
  Batch compatible tests where practical, wait efficiently, and inspect failures
  in detail.
- Repeat or broaden verification when changes, failures, or unresolved risks
  justify it. Do not rerun unchanged successful checks solely for reassurance,
  or skip required verification to save time or tokens.
- Run a single test class with
  `./gradlew :<module>:test --tests <fully.qualified.TestClass>`. Tests run
  against H2 by default. For container-backed databases, use `docker_db.sh`
  and the corresponding Gradle database profile from the database table in
  `README.adoc`. Script names and profile names are not necessarily the same:
  for example, start PostgreSQL with `./docker_db.sh postgresql` and select it
  for tests with `-Pdb=pgsql_ci`. Running `./docker_db.sh` without an argument
  lists the available container names.
- Run `./gradlew :<affected-module>:spotlessApply :<affected-module>:formatChecks`
  for each affected module with applicable formatting checks.
- This branch does not provide the repository-wide `sourceHeadersCheck` or
  `sourceHeadersApply` tasks. If no formatting task covers the changed files,
  including root-level documentation or resources, state that and perform
  appropriate file-level checks.
- Perform applicable formatting checks after edits and before
  committing or pushing. Inspect the resulting diff and repeat affected checks
  when formatting changes warrant it. A successful run satisfies subsequent
  commit and push preparation while the relevant files remain unchanged. If
  required validation is awaiting authorization, do not commit or push until
  it is completed or the user explicitly waives it.
- Run individual test methods while debugging: `@SessionFactory` rebuilds after
  failures, losing `@BeforeAll` data. Run the whole class when expecting success.
- Prefer JetBrains MCP run configuration tools when connected and suitable for
  the authorized test scope. Otherwise, use Gradle from the shell and explain
  the fallback.
- Avoid concurrent Gradle invocations that share mutable build or test outputs.
  Where parallel runs are otherwise safe and authorized, compile once first
  with `./gradlew <module>:testClasses` to avoid concurrent compilation.
  Compiling beforehand does not by itself make overlapping runs safe.

## Documentation

- Report noteworthy user-facing features in `whats-new.adoc` in the repository
  root.
- Report changes affecting existing applications or requiring migration action
  in `migration-guide.adoc` in the repository root, including relevant API,
  default configuration, and behavioral changes.
- Update the corresponding documentation in the `documentation` module when
  changing or extending documented features. Add reference documentation for
  new features whose configuration or use needs explanation.
