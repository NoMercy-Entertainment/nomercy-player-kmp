import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { generate, verify, parseTable, readBundle } from './generate-error-text.mjs';

const web = process.argv[2];
const source = (file) => readFileSync(`${web}/packages/core/src/${file}`, 'utf8');
const table = source('errors/errorKeys.ts');
const formatter = source('errors/errorText.ts');
const english = source('i18n/en.ts');

test('the full video contract is present', () => {
	const path = new URL('../packages/video-player/contract/contract.json', import.meta.url);
	const { errors } = JSON.parse(readFileSync(path, 'utf8'));
	assert.ok(errors.length > 80);
});

test('both Kotlin files match the web source', () => {
	const files = generate(web);
	assert.equal(files.size, 2);
	assert.deepEqual(verify(files), []);
	const [file] = files.keys();
	assert.deepEqual(verify(new Map([[file, 'wrong copy']])), [file]);
});

test('a code cannot disappear from the table or appear in both groups', () => {
	const missing = table.replace(/.*'core:network\/not-found'.*\n/, '');
	assert.throws(() => parseTable(missing, formatter), /core:network\/not-found/);
	const duplicate = table.replace('cast:message/unreadable', 'core:network/not-found');
	assert.throws(() => parseTable(duplicate, formatter), /duplicate/);
});

test('a different web fallback and variable list reach the native table', () => {
	const changed = formatter.replace('allDecodeFailed', 'other').replace("'codec'", "'format'");
	const result = parseTable(table, changed);
	assert.equal(result.fallback, 'core.media.other');
	assert.equal(result.variables[0], 'format');
	assert.throws(() => parseTable(table, ''), /errorText/);
});

test('a new reason and a missing language entry fail before writing', () => {
	const keys = parseTable(table, formatter).keys;
	assert.throws(() => readBundle(english, [...keys, 'core.reason.future']), /future/);
	const missing = source('i18n/nl.ts').replace('core.player.problem', 'wrong');
	assert.throws(() => readBundle(missing, keys), /core.player.problem/);
});

test('apostrophes survive and changed placeholders fail', () => {
	const keys = parseTable(table, formatter).keys;
	const italian = readBundle(source('i18n/it.ts'), keys);
	assert.match(italian[keys.indexOf('core.reason.video_size_unsupported')], /^L'immagine/);
	const wrong = english.replace('play {codec} video', 'play {format} video');
	assert.throws(() => readBundle(wrong, keys, readBundle(english, keys)), /video_codec_missing/);
});
