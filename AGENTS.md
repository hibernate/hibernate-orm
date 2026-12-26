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

## Security model

- When changing security-relevant behavior, review the security model in
  `documentation/src/main/asciidoc/userguide/chapters/security/Security.adoc`
  and update it and related feature warnings as needed.

## Code style

The authoritative formatting reference is the in-tree IntelliJ code style
config at `.idea/codeStyles/Project.xml`. Read it when generating or editing
code to match the project's formatting conventions (wrapping, spacing,
indentation, brace placement, etc.).

Explicit formatting rules in this file take precedence over the IntelliJ XML
where they differ. Otherwise, follow the XML.

Spotless does not apply the IntelliJ style. It only removes recognized license
headers and unused imports, converts leading spaces to tabs, trims trailing
whitespace, and ensures a final newline. It runs automatically before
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
- Do not add file license headers to newly created source files. Do not remove
  existing license headers by hand: Spotless removes the recognized ones.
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
- Prefer adding a test method to an existing test class that already defines
  the mapping model the test needs, rather than creating a new test class.
- Do not create a test class that extends another concrete test class in
  order to re-run all of its tests under a different setting. Put only the
  tests which that setting can affect where both configurations run them,
  for example in a shared abstract base class, and leave the rest in a
  single configuration.
- Before adding a dimension to a parameterized test or parameterized class,
  identify which tests that dimension can affect and apply it only to those.
  Do not multiply an entire class by a dimension which most of its tests
  ignore.
- Do not use fixed sleeps to wait for another thread or for a timeout. Use a
  latch, a barrier, or polling with a short interval and a bounded deadline.
  When a real timeout must elapse, use the smallest value that is reliable.
- Keep test classes fast. The build reports test classes that exceed a
  per-class time budget; treat a new warning as a defect in the test.
- Use Hibernate's testing extensions, such as `@DomainModel`, `@SessionFactory`,
  and `@ServiceRegistry`, as appropriate to the test's needs. Plain unit tests
  do not require these extensions.
- Do not use mock objects or Mockito in tests unless it is really necessary.
- Do not write tests with fake `Dialect`s just so behavior which targets some 
  other database can be tested on h2. Where reasonable, tests should work
  portably across as many supported databases as possible.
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

## Starting test databases

- Test databases run on podman or docker. A test database may be started via
  the `./db.sh` script. Find more information in `README.adoc`.