import assert from 'node:assert/strict';
import { test } from 'node:test';
import { checksumFor, findExistingVersion, latestPublished, matchingVersion, publicCurseForgeFile, releaseMetadata } from './modrinth-release.mjs';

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
