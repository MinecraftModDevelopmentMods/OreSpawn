import assert from 'node:assert/strict';
import { createHash, randomUUID } from 'node:crypto';
import { appendFile, mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';

export const repository = 'MinecraftModDevelopmentMods/OreSpawn';
export const project = 'cXWN0TpD';

export function latestPublished(releases) {
  const latest = new Map();
  for (const release of releases) {
    if (release.draft || release.prerelease || !/^4\.\d+\.\d+\.\d+$/.test(release.tag_name)) continue;
    const parts = release.tag_name.split('.').map(Number);
    const previous = latest.get(parts[3]);
    const older = previous?.split('.').map(Number);
    if (!older || parts[1] > older[1] || (parts[1] === older[1] && parts[2] > older[2])) {
      latest.set(parts[3], release.tag_name);
    }
  }
  return [...latest.values()].sort((a, b) => Number(a.split('.')[3]) - Number(b.split('.')[3]));
}

export function releaseMetadata(version, properties) {
  assert.match(version, /^4\.\d+\.\d+\.\d+$/);
  const values = Object.fromEntries(properties.split(/\r?\n/).filter(line => /^[a-z_]+=/.test(line))
    .map(line => [line.slice(0, line.indexOf('=')), line.slice(line.indexOf('=') + 1).trim()]));
  assert.equal(values.mod_id, 'orespawn');
  assert.equal(values.mod_version, version, 'Tagged version differs from the requested release');
  assert.ok(['forge', 'neoforge'].includes(values.loader_name), 'Unsupported loader');
  assert.equal(values.curseforge_project_id, '245586');
  const minecraft = values.minecraft_version?.split('.').map(Number);
  assert.ok(minecraft?.length >= 2 && minecraft.length <= 3 && minecraft.every(Number.isInteger), 'Invalid Minecraft version');
  const suffix = `${minecraft[0]}${String(minecraft[1]).padStart(2, '0')}${String(minecraft[2] ?? 0).padStart(2, '0')}${values.loader_name === 'forge' ? 1 : 2}`;
  assert.equal(version.split('.')[3], suffix, 'Minecraft version or loader differs from the release suffix');
  const base = `OreSpawn-${version}`;
  return {
    version, minecraft: values.minecraft_version, loader: values.loader_name,
    name: `OreSpawn ${version} for Minecraft ${values.minecraft_version} (${values.loader_name === 'forge' ? 'Forge' : 'NeoForge'})`,
    files: [`${base}.jar`, `${base}-sources.jar`, `${base}-javadoc.jar`],
  };
}

export function checksumFor(manifest, filename) {
  const matches = manifest.split(/\r?\n/).map(line => /^([a-fA-F0-9]{64})\s+\*?(.+)$/.exec(line))
    .filter(match => match?.[2] === filename);
  assert.equal(matches.length, 1, `Expected one published checksum for ${filename}`);
  return matches[0][1].toLowerCase();
}

export function matchingVersion(versions, metadata, hashes) {
  const matches = versions.filter(version => version.version_number === metadata.version);
  assert.ok(matches.length <= 1, 'Multiple Modrinth versions use this release number');
  if (!matches.length) return undefined;
  const existing = matches[0];
  assert.equal(existing.project_id, project, 'Existing Modrinth project differs');
  assert.equal(existing.status, 'listed', 'Existing Modrinth version is not public');
  assert.deepEqual(existing.game_versions, [metadata.minecraft], 'Existing Minecraft metadata differs');
  assert.deepEqual(existing.loaders, [metadata.loader], 'Existing loader differs');
  assert.equal(existing.version_type, metadata.releaseType ?? 'release', 'Existing release channel differs');
  assert.deepEqual(existing.dependencies, [], 'OreSpawn does not require another mod');
  assert.equal(existing.files.length, metadata.files.length, 'Existing file set differs');
  for (const filename of metadata.files) {
    const file = existing.files.find(file => file.filename === filename);
    assert.equal(file?.hashes.sha512, hashes[filename].sha512, `Existing file differs: ${filename}`);
    assert.equal(file.size, hashes[filename].bytes, `Existing file size differs: ${filename}`);
    assert.equal(file.primary, filename === metadata.files[0], 'Existing primary file differs');
  }
  return existing;
}

export async function json(url, { allowNotFound = false } = {}) {
  const headers = { 'User-Agent': 'OreSpawn-release/1.0 (github.com/MinecraftModDevelopmentMods/OreSpawn)' };
  if (url.startsWith('https://api.github.com/') && process.env.GH_TOKEN) headers.Authorization = `Bearer ${process.env.GH_TOKEN}`;
  const response = await fetch(url, { headers, signal: AbortSignal.timeout(60000) });
  if (allowNotFound && response.status === 404) return undefined;
  assert.ok(response.ok, `Request failed (${response.status}): ${url}`);
  return response.json();
}

export async function findExistingVersion(metadata, hashes, request = json) {
  // The project-wide version listing can lag behind a successful upload.
  const version = await request(`https://api.modrinth.com/v2/project/${project}/version/${encodeURIComponent(metadata.version)}`, { allowNotFound: true });
  return matchingVersion(version ? [version] : [], metadata, hashes);
}

async function output(name, value) {
  if (!process.env.GITHUB_OUTPUT) return;
  const delimiter = randomUUID();
  await appendFile(process.env.GITHUB_OUTPUT, `${name}<<${delimiter}\n${value}\n${delimiter}\n`);
}

export async function selectVersions() {
  const requested = process.env.RELEASE_VERSION;
  const releaseType = process.env.RELEASE_TYPE || 'release';
  assert.ok(['release', 'beta', 'alpha'].includes(releaseType), 'Invalid release channel');
  let versions = [requested];
  if (requested === 'latest-published') {
    assert.ok(!process.env.RELEASE_ARTIFACT, 'A release bundle can only be used for one explicit version');
    assert.equal(releaseType, 'release', 'Batch backfills select stable releases only');
    const releases = [];
    for (let page = 1; ; page++) {
      const batch = await json(`https://api.github.com/repos/${repository}/releases?per_page=100&page=${page}`);
      releases.push(...batch);
      if (batch.length < 100) break;
    }
    const widget = await json('https://api.cfwidget.com/245586');
    const stableFiles = new Set(widget.files.filter(file => file.type === 'release').map(file => file.name));
    versions = latestPublished(releases.filter(release => stableFiles.has(`OreSpawn-${release.tag_name}.jar`)));
    assert.ok(versions.length, 'No published OreSpawn 4 releases found');
  }
  for (const version of versions) assert.match(version, /^4\.\d+\.\d+\.\d+$/);
  await output('versions', JSON.stringify(versions));
  console.log(JSON.stringify(versions));
  return versions;
}

export function publicCurseForgeFile(files, metadata, mainSize) {
  const matches = files.filter(file => file.name === metadata.files[0]);
  assert.equal(matches.length, 1, 'Expected one public CurseForge main file');
  const file = matches[0];
  assert.equal(file.type, metadata.releaseType ?? 'release');
  assert.equal(file.filesize, mainSize, 'CurseForge size differs from GitHub');
  assert.ok(file.versions.includes(metadata.minecraft), 'CurseForge Minecraft metadata differs');
  assert.ok(file.versions.includes(metadata.loader === 'forge' ? 'Forge' : 'NeoForge'), 'CurseForge loader differs');
  assert.ok(!file.versions.includes(metadata.loader === 'forge' ? 'NeoForge' : 'Forge'), 'CurseForge loader is ambiguous');
  return { id: file.id, url: file.url };
}

export async function prepare(directory) {
  const version = process.env.RELEASE_VERSION;
  assert.match(version ?? '', /^4\.\d+\.\d+\.\d+$/);
  const releaseType = process.env.RELEASE_TYPE || 'release';
  assert.ok(['release', 'beta', 'alpha'].includes(releaseType), 'Invalid release channel');
  const preparedArtifact = process.env.RELEASE_ARTIFACT;
  const release = await json(`https://api.github.com/repos/${repository}/releases/tags/${version}`);
  assert.ok(!release.draft && !release.prerelease, 'Only published stable releases can be copied');
  const source = await json(`https://api.github.com/repos/${repository}/contents/gradle.properties?ref=${version}`);
  const metadata = releaseMetadata(version, Buffer.from(source.content, 'base64').toString('utf8'));
  metadata.releaseType = releaseType;
  const modrinthProject = await json(`https://api.modrinth.com/v2/project/${project}`);
  assert.equal(modrinthProject.source_url, `https://github.com/${repository}`);
  assert.equal(modrinthProject.status, 'approved');
  await mkdir(directory, { recursive: true });
  for (const filename of [...metadata.files, 'SHA256SUMS']) {
    const asset = release.assets.find(asset => asset.name === filename);
    assert.ok(asset, `Published release is missing ${filename}`);
    let bytes;
    if (preparedArtifact) {
      bytes = await readFile(join(directory, filename));
    } else {
      const response = await fetch(asset.browser_download_url, { signal: AbortSignal.timeout(120000) });
      assert.ok(response.ok, `Published asset download failed: ${filename}`);
      bytes = Buffer.from(await response.arrayBuffer());
    }
    assert.equal(bytes.length, asset.size, `Published size differs: ${filename}`);
    if (asset.digest) assert.equal(`sha256:${createHash('sha256').update(bytes).digest('hex')}`, asset.digest);
    if (!preparedArtifact) await writeFile(join(directory, filename), bytes, { flag: 'wx' });
  }
  const manifest = await readFile(join(directory, 'SHA256SUMS'), 'utf8');
  const hashes = {};
  for (const filename of metadata.files) {
    const bytes = await readFile(join(directory, filename));
    const sha256 = createHash('sha256').update(bytes).digest('hex');
    assert.equal(sha256, checksumFor(manifest, filename), `Published SHA256 mismatch: ${filename}`);
    hashes[filename] = { sha256, sha512: createHash('sha512').update(bytes).digest('hex'), bytes: bytes.length };
  }
  let curseforge;
  if (preparedArtifact) {
    // The caller has completed the upload; its public listing may still be pending.
    curseforge = { uploadCompletedByReleaseWorkflow: true, publicListingChecked: false };
  } else {
    const widget = await json('https://api.cfwidget.com/245586');
    curseforge = publicCurseForgeFile(widget.files, metadata, hashes[metadata.files[0]].bytes);
  }
  const existing = await findExistingVersion(metadata, hashes);
  // Keep the original public notes, including their links and release history.
  await writeFile(join(directory, 'CHANGELOG.md'), release.body || `[Release notes](${release.html_url})\n`, { flag: 'wx' });
  await writeFile(join(directory, 'modrinth-receipt.json'), JSON.stringify({ metadata, hashes, curseforge, preparedArtifact, githubRelease: release.html_url, existingVersion: existing?.id }, null, 2));
  for (const [name, value] of Object.entries({ name: metadata.name, minecraft: metadata.minecraft, loader: metadata.loader,
    files: metadata.files.map(file => join(directory, file)).join('\n'), publish: String(!existing), existing_version: existing?.id ?? '' })) await output(name, value);
  console.log(`${version}: ${existing ? 'identical release already published' : 'published files verified and ready to copy'}`);
}

export async function verify(directory) {
  const receipt = JSON.parse(await readFile(join(directory, 'modrinth-receipt.json'), 'utf8'));
  const id = process.env.MODRINTH_VERSION;
  assert.match(id ?? '', /^[a-zA-Z0-9]+$/, 'Missing Modrinth version ID');
  const published = await json(`https://api.modrinth.com/v2/version/${id}`);
  const version = matchingVersion([published], receipt.metadata, receipt.hashes);
  assert.ok(version, 'Published version number differs');
  assert.equal(version.environment, 'client_and_server');
  for (const file of version.files) {
    const response = await fetch(file.url, { signal: AbortSignal.timeout(120000) });
    assert.ok(response.ok, `Public Modrinth download failed: ${file.filename}`);
    const bytes = Buffer.from(await response.arrayBuffer());
    assert.equal(bytes.length, receipt.hashes[file.filename].bytes);
    assert.equal(createHash('sha256').update(bytes).digest('hex'), receipt.hashes[file.filename].sha256);
  }
  receipt.publishedVersion = version.id;
  receipt.publicDownloadsVerified = true;
  receipt.verifiedAt = new Date().toISOString();
  receipt.url = `https://modrinth.com/mod/mmd-orespawn/version/${version.id}`;
  await writeFile(join(directory, 'modrinth-receipt.json'), JSON.stringify(receipt, null, 2));
  console.log(`Verified public release ${receipt.url}`);
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  assert.equal(process.env.GITHUB_REPOSITORY, repository, 'Publishing is restricted to the MMD repository');
  const directory = join(process.env.RUNNER_TEMP, 'release-input');
  if (process.argv[2] === 'select') await selectVersions();
  else if (process.argv[2] === 'prepare') await prepare(directory);
  else if (process.argv[2] === 'verify') await verify(directory);
  else throw new Error(`Unknown command: ${process.argv[2]}`);
}
