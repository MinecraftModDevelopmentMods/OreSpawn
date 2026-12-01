# Publishing to Modrinth

The normal **Release OreSpawn** workflow now publishes to Modrinth automatically
after Maven, CurseForge and GitHub succeed. It uses the original release bundle,
checks it against the GitHub release assets and downloads the public Modrinth
files to verify their checksums. Nothing is rebuilt. The release, beta or alpha
choice applies to CurseForge and Modrinth; GitHub still uses an ordinary release.

`MODRINTH_TOKEN` is checked with the other credentials before any publication
begins. A missing token stops the release. A Modrinth failure leaves the earlier
publications intact and marks the run as failed; it never replaces their files.
Inspect the logs and receipt before retrying failed jobs, or use the manual copy
workflow below for the same version and channel. Existing identical Modrinth
uploads are verified and reused.

CurseForge can take time to expose a newly uploaded file publicly. The automatic
job runs only after its upload succeeds, so it checks the original bundle and
GitHub assets rather than waiting for that listing. Its receipt explicitly says
the public CurseForge listing was not checked. Manual backfills still require
matching public CurseForge metadata.

## Copying an older release

Run **Copy published OreSpawn releases to Modrinth** from the MMD repository's
Actions page. Enter a published four-part version, or `latest-published` to
copy the newest stable OreSpawn 4 release for each Minecraft version and loader.
For a single version, choose the matching release, beta or alpha channel.
`latest-published` selects stable releases only. Tick the confirmation box to
publish. The repository needs a `MODRINTH_TOKEN`
secret with permission to create versions on the MMD OreSpawn project.

This workflow downloads existing GitHub release jars, checks their published
SHA-256 checksums and checks the public CurseForge main-file metadata. It does
not build code, create release tags, change dependencies or publish to Maven or
CurseForge. Local candidates and unreleased branches are never selected.

Each Modrinth version keeps the original version number, release notes, exact
Minecraft version and loader. The ordinary jar is the primary download; source
and Javadoc jars are additional files. Modrinth records the upload date, not the
original release date.

An identical existing upload is reused. A conflicting version number, loader,
file set or checksum stops publication rather than replacing files. After an
upload the workflow downloads all three files anonymously and verifies them
against the original release checksums. Its receipt is retained as an Actions
artifact. If verification fails after uploading, inspect the receipt and public
version before retrying; do not delete or publish another copy blindly.

Future releases use the normal release workflow; there is no separate Modrinth
step to start by hand.
