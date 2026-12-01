# Copying published releases to Modrinth

Run **Copy published OreSpawn releases to Modrinth** from the MMD repository's
Actions page. Enter a published four-part version, or `latest-published` to
copy the newest stable OreSpawn 4 release for each Minecraft version and loader.
Tick the confirmation box to publish. The repository needs a `MODRINTH_TOKEN`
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

The normal release workflow is unchanged. For a future release, run this copy
workflow after its GitHub and CurseForge files are public.
