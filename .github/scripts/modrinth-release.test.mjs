import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { test } from 'node:test';
import { checksumFor, findExistingVersion, latestPublished, matchingVersion, prepare, publicCurseForgeFile, releaseMetadata, selectVersions } from './modrinth-release.mjs';

const properties = 'mod_id=orespawn\nmod_version=4.1.1.121012\nminecraft_version=1.21.1\nloader_name=neoforge\ncurseforge_project_id=245586';
const metadata = releaseMetadata('4.1.1.121012', properties);
const hashes = Object.fromEntries(metadata.files.map(file => [file, { sha512: 'abc', bytes: 42 }]));
const existing = {
  id: 'existing', project_id: 'cXWN0TpD', version_number: metadata.version,
  game_versions: [metadata.minecraft], loaders: [metadata.loader], status: 'listed',
  version_type: 'release', dependencies: [],
  files: metadata.files.map((filename, index) => ({ filename, primary: index === 0, size: 42, hashes: { sha512: 'abc' } })),
};

test('select the latest public stable release per target, including targets still on 4.0', () => {
  const releases = ['4.1.1.121012', '4.1.7.121011', '4.0.16.2602002', '4.0.20.121011', '4.1.2.121012', '3.3.1', '4.2.0.121011'].map(tag_name => ({ tag_name }));
  releases.push({ tag_name: '4.2.1.121011', prerelease: true }, { tag_name: '4.9.9.121012', draft: true });
  assert.deepEqual(latestPublished(releases), ['4.2.0.121011', '4.1.2.121012', '4.0.16.2602002']);
});

test('metadata comes from the exact published tag and produces the three existing filenames', () => {
  assert.equal(metadata.minecraft, '1.21.1');
  assert.equal(metadata.loader, 'neoforge');
  assert.deepEqual(metadata.files, ['OreSpawn-4.1.1.121012.jar', 'OreSpawn-4.1.1.121012-sources.jar', 'OreSpawn-4.1.1.121012-javadoc.jar']);
  const forge = releaseMetadata('4.1.7.110021', properties.replace('4.1.1.121012', '4.1.7.110021').replace('1.21.1', '1.10.2').replace('neoforge', 'forge'));
  assert.equal(forge.loader, 'forge');
  const modern = releaseMetadata('4.0.16.2602002', properties.replace('4.1.1.121012', '4.0.16.2602002').replace('1.21.1', '26.2'));
  assert.equal(modern.minecraft, '26.2');
});

for (const [label, changed] of [
  ['wrong mod', properties.replace('mod_id=orespawn', 'mod_id=another')],
  ['wrong version', properties.replace('mod_version=4.1.1', 'mod_version=4.1.2')],
  ['wrong loader', properties.replace('neoforge', 'forge')],
  ['unsupported loader', properties.replace('neoforge', 'fabric')],
  ['wrong Minecraft version', properties.replace('1.21.1', '1.21.11')],
  ['wrong CurseForge project', properties.replace('245586', '123')],
]) test(`reject ${label}`, () => assert.throws(() => releaseMetadata(metadata.version, changed)));

test('checksum entries require the exact filename and cannot be missing or duplicated', () => {
  const hash = 'aB'.repeat(32);
  assert.equal(checksumFor(`${hash}  main.jar\r\n`, 'main.jar'), hash.toLowerCase());
  assert.equal(checksumFor(`${hash} *main.jar\n`, 'main.jar'), hash.toLowerCase());
  assert.throws(() => checksumFor(`${hash}  wrong.jar`, 'main.jar'));
  assert.throws(() => checksumFor(`${hash}  main.jar\n${hash}  main.jar`, 'main.jar'));
});

test('identical public uploads are reused and duplicate version numbers are rejected', () => {
  assert.equal(matchingVersion([existing], metadata, hashes).id, 'existing');
  assert.equal(matchingVersion([], metadata, hashes), undefined);
  assert.throws(() => matchingVersion([existing, existing], metadata, hashes));
});

for (const [label, change] of [
  ['project', value => { value.project_id = 'another'; }],
  ['status', value => { value.status = 'unlisted'; }],
  ['Minecraft version', value => { value.game_versions = ['1.20.1']; }],
  ['loader', value => { value.loaders = ['forge']; }],
  ['release channel', value => { value.version_type = 'alpha'; }],
  ['dependencies', value => { value.dependencies = [{ project_id: 'another', dependency_type: 'required' }]; }],
  ['file set', value => { value.files.pop(); }],
  ['hash', value => { value.files[0].hashes.sha512 = 'different'; }],
  ['size', value => { value.files[0].size++; }],
  ['primary file', value => { value.files[1].primary = true; }],
]) test(`stop rather than replace an existing upload with a conflicting ${label}`, () => {
  const changed = structuredClone(existing);
  change(changed);
  assert.throws(() => matchingVersion([changed], metadata, hashes));
});

test('duplicate protection uses the direct version endpoint and does not treat an API error as absence', async () => {
  const request = async (url, options) => {
    assert.equal(url, 'https://api.modrinth.com/v2/project/cXWN0TpD/version/4.1.1.121012');
    assert.equal(options.allowNotFound, true);
    return existing;
  };
  assert.equal((await findExistingVersion(metadata, hashes, request)).id, 'existing');
  assert.equal(await findExistingVersion(metadata, hashes, async () => undefined), undefined);
  await assert.rejects(findExistingVersion(metadata, hashes, async () => { throw new Error('HTTP 503'); }), /HTTP 503/);
});

test('require an exact public CurseForge release with the matching loader, game and size', () => {
  const file = { id: 123, url: 'https://www.curseforge.com/example', name: metadata.files[0], type: 'release', filesize: 42, versions: ['1.21.1', 'NeoForge'] };
  assert.deepEqual(publicCurseForgeFile([file], metadata, 42), { id: 123, url: file.url });
  assert.throws(() => publicCurseForgeFile([], metadata, 42));
  assert.throws(() => publicCurseForgeFile([file, file], metadata, 42));
  assert.throws(() => publicCurseForgeFile([{ ...file, type: 'beta' }], metadata, 42));
  assert.throws(() => publicCurseForgeFile([file], metadata, 43));
  assert.throws(() => publicCurseForgeFile([{ ...file, versions: ['1.20.1', 'NeoForge'] }], metadata, 42));
  assert.throws(() => publicCurseForgeFile([{ ...file, versions: ['1.21.1', 'Forge'] }], metadata, 42));
  assert.throws(() => publicCurseForgeFile([{ ...file, versions: ['1.21.1', 'Forge', 'NeoForge'] }], metadata, 42));
});

for (const channel of ['beta', 'alpha']) test(`preserve the ${channel} channel and reject a conflicting existing channel`, () => {
  const expected = { ...metadata, releaseType: channel };
  assert.equal(matchingVersion([{ ...existing, version_type: channel }], expected, hashes).id, existing.id);
  assert.throws(() => matchingVersion([existing], expected, hashes));
  const file = { id: 123, name: metadata.files[0], type: channel, filesize: 42, versions: ['1.21.1', 'NeoForge'] };
  assert.equal(publicCurseForgeFile([file], expected, 42).id, 123);
});

async function releaseFixture(t, useArtifact = true) {
  const directory = await mkdtemp(join(tmpdir(), 'orespawn-modrinth-'));
  const saved = Object.fromEntries(['RELEASE_VERSION', 'RELEASE_TYPE', 'RELEASE_ARTIFACT', 'GITHUB_OUTPUT'].map(key => [key, process.env[key]]));
  t.after(async () => {
    for (const [key, value] of Object.entries(saved)) {
      if (value === undefined) delete process.env[key];
      else process.env[key] = value;
    }
    assert.equal(dirname(directory), resolve(tmpdir()));
    await rm(directory, { recursive: true });
  });
  process.env.RELEASE_VERSION = metadata.version;
  process.env.RELEASE_TYPE = 'release';
  process.env.RELEASE_ARTIFACT = useArtifact ? 'original-release-bundle' : '';
  delete process.env.GITHUB_OUTPUT;
  const payloads = Object.fromEntries(metadata.files.map(filename => [filename, Buffer.from(`published bytes: ${filename}`)]));
  const digest = bytes => createHash('sha256').update(bytes).digest('hex');
  payloads.SHA256SUMS = Buffer.from(metadata.files.map(filename => `${digest(payloads[filename])}  ${filename}\n`).join(''));
  const release = {
    tag_name: metadata.version, draft: false, prerelease: false,
    body: 'Original public notes.', html_url: 'https://github.com/MinecraftModDevelopmentMods/OreSpawn/releases/example',
    assets: Object.entries(payloads).map(([name, bytes]) => ({ name, size: bytes.length, digest: `sha256:${digest(bytes)}`, browser_download_url: `https://downloads.example/${name}` })),
  };
  if (useArtifact) for (const [name, bytes] of Object.entries(payloads)) await writeFile(join(directory, name), bytes);
  const requested = [];
  t.mock.method(globalThis, 'fetch', async url => {
    requested.push(url);
    if (url.includes('/releases/tags/')) return Response.json(release);
    if (url.includes('/contents/gradle.properties')) return Response.json({ content: Buffer.from(properties).toString('base64') });
    if (url.endsWith('/project/cXWN0TpD')) return Response.json({ source_url: 'https://github.com/MinecraftModDevelopmentMods/OreSpawn', status: 'approved' });
    if (url.includes('/project/cXWN0TpD/version/')) return new Response('', { status: 404 });
    if (url.startsWith('https://downloads.example/')) return new Response(payloads[url.split('/').at(-1)]);
    if (url.includes('/releases?per_page=')) return Response.json([release, { tag_name: '4.1.2.121012' }]);
    if (url === 'https://api.cfwidget.com/245586') {
      assert.equal(useArtifact, false, 'Automatic publishing must not wait for a public CurseForge listing');
      return Response.json({ files: [
        { id: 123, name: metadata.files[0], type: process.env.RELEASE_TYPE, filesize: payloads[metadata.files[0]].length, versions: ['1.21.1', 'NeoForge'] },
        { name: 'OreSpawn-4.1.2.121012.jar', type: 'alpha' },
      ] });
    }
    throw new Error(`Unexpected request: ${url}`);
  });
  return { directory, payloads, requested };
}

test('automatic publishing reuses the exact bundle without downloading jars or waiting for CurseForge', async t => {
  const fixture = await releaseFixture(t);
  await prepare(fixture.directory);
  const receipt = JSON.parse(await readFile(join(fixture.directory, 'modrinth-receipt.json'), 'utf8'));
  assert.equal(receipt.preparedArtifact, 'original-release-bundle');
  assert.deepEqual(receipt.curseforge, { uploadCompletedByReleaseWorkflow: true, publicListingChecked: false });
  assert.equal(receipt.metadata.releaseType, 'release');
  assert.equal(fixture.requested.some(url => url.startsWith('https://downloads.example/')), false);
  for (const [name, bytes] of Object.entries(fixture.payloads)) assert.deepEqual(await readFile(join(fixture.directory, name)), bytes);
  assert.equal(await readFile(join(fixture.directory, 'CHANGELOG.md'), 'utf8'), 'Original public notes.');
});

test('a same-size corrupt artifact cannot pass even with an edited checksum manifest', async t => {
  const fixture = await releaseFixture(t);
  const name = metadata.files[0];
  const changed = Buffer.from(fixture.payloads[name]);
  changed[0] ^= 1;
  await writeFile(join(fixture.directory, name), changed);
  const manifest = fixture.payloads.SHA256SUMS.toString().replace(createHash('sha256').update(fixture.payloads[name]).digest('hex'), createHash('sha256').update(changed).digest('hex'));
  await writeFile(join(fixture.directory, 'SHA256SUMS'), manifest);
  await assert.rejects(prepare(fixture.directory), /sha256/);
});

test('missing bundle files stop publication rather than falling back to another jar', async t => {
  const fixture = await releaseFixture(t);
  await rm(join(fixture.directory, metadata.files[1]));
  await assert.rejects(prepare(fixture.directory), /ENOENT/);
  assert.equal(fixture.requested.some(url => url.startsWith('https://downloads.example/')), false);
});

test('manual recovery downloads original files and checks the chosen public channel', async t => {
  const fixture = await releaseFixture(t, false);
  process.env.RELEASE_TYPE = 'beta';
  await prepare(fixture.directory);
  const receipt = JSON.parse(await readFile(join(fixture.directory, 'modrinth-receipt.json'), 'utf8'));
  assert.equal(receipt.metadata.releaseType, 'beta');
  assert.equal(receipt.curseforge.id, 123);
  assert.equal(fixture.requested.filter(url => url.startsWith('https://downloads.example/')).length, 4);
});

test('a batch cannot reuse one artifact or label alpha releases as stable', async t => {
  await releaseFixture(t, true);
  process.env.RELEASE_VERSION = 'latest-published';
  await assert.rejects(selectVersions(), /one explicit version/);
  process.env.RELEASE_ARTIFACT = '';
  process.env.RELEASE_TYPE = 'alpha';
  await assert.rejects(selectVersions(), /stable releases only/);
});

test('latest-published excludes newer alpha files even when GitHub calls them ordinary releases', async t => {
  await releaseFixture(t, false);
  process.env.RELEASE_VERSION = 'latest-published';
  assert.deepEqual(await selectVersions(), [metadata.version]);
});

test('invalid channels stop before publication', async t => {
  const fixture = await releaseFixture(t);
  process.env.RELEASE_TYPE = 'preview';
  await assert.rejects(prepare(fixture.directory), /Invalid release channel/);
  assert.deepEqual(fixture.requested, []);
});

test('the release workflow calls Modrinth only after GitHub and passes the original bundle and secret', async () => {
  const workflow = await readFile(new URL('../workflows/deploy-release.yml', import.meta.url), 'utf8');
  const job = workflow.slice(workflow.indexOf('\n  publish_modrinth:'));
  assert.match(job, /needs:\n      - preflight\n      - build\n      - publish_github/);
  assert.match(job, /uses: \.\/\.github\/workflows\/publish-modrinth.yml/);
  assert.match(job, /artifact_name: \$\{\{ needs.build.outputs.artifact_name \}\}/);
  assert.match(job, /release_type: \$\{\{ inputs.curseforge_release_level \}\}/);
  assert.match(job, /confirm_live_publication: \$\{\{ inputs.confirm_live_publication \}\}/);
  assert.match(job, /MODRINTH_TOKEN: \$\{\{ secrets.MODRINTH_TOKEN \}\}/);
  const confirmation = workflow.slice(workflow.indexOf('\n  release_confirmation:'), workflow.indexOf('\n  create_release_tag:'));
  assert.match(confirmation, /for name in CURSEFORGE_TOKEN MODRINTH_TOKEN /);
});
