import { test } from 'node:test';
import assert from 'node:assert/strict';
import { CYCLONE_LEVELS, RAIN_LEVELS, levelInfo } from '../src/warnings/levels.js';

const SEVERITIES = ['Minor', 'Moderate', 'Severe', 'Extreme'];
const IMPACTS = ['none', 'caution', 'avoid', 'stay_home'];

test('cyclone and rain levels have the expected keys', () => {
  assert.deepEqual(Object.keys(CYCLONE_LEVELS), ['class_1', 'class_2', 'class_3', 'class_4', 'termination']);
  assert.deepEqual(Object.keys(RAIN_LEVELS), ['heavy', 'torrential']);
});

test('every level has a CAP severity, a driving impact and texts in both languages', () => {
  for (const [name, level] of Object.entries({ ...CYCLONE_LEVELS, ...RAIN_LEVELS })) {
    assert.ok(SEVERITIES.includes(level.severity), `${name} severity`);
    assert.ok(IMPACTS.includes(level.drivingImpact), `${name} drivingImpact`);
    for (const field of ['name', 'headline', 'advice']) {
      assert.deepEqual(Object.keys(level[field]).sort(), ['en', 'fr'], `${name} ${field} languages`);
      assert.ok(level[field].en.length > 5 && level[field].fr.length > 5, `${name} ${field} not empty`);
      assert.notEqual(level[field].en, level[field].fr, `${name} ${field} translated`);
    }
  }
});

test('driving impact rises with the cyclone class', () => {
  const order = IMPACTS;
  const rank = (k) => order.indexOf(CYCLONE_LEVELS[k].drivingImpact);
  assert.ok(rank('class_1') <= rank('class_2'));
  assert.ok(rank('class_2') < rank('class_3'));
  assert.equal(CYCLONE_LEVELS.class_3.drivingImpact, 'avoid');
  assert.equal(CYCLONE_LEVELS.class_4.drivingImpact, 'stay_home');
  assert.equal(RAIN_LEVELS.torrential.drivingImpact, 'avoid');
  assert.match(CYCLONE_LEVELS.class_3.advice.en, /non-essential travel/);
});

test('headlines while in force are the name plus "in force"', () => {
  for (const [key, level] of Object.entries({ ...CYCLONE_LEVELS, ...RAIN_LEVELS })) {
    if (key === 'termination') continue;
    assert.equal(level.headline.en, `${level.name.en} in force`, key);
    assert.equal(level.headline.fr, `${level.name.fr} en vigueur`, key);
  }
  assert.deepEqual(CYCLONE_LEVELS.class_2.name, { en: 'Cyclone warning Class II', fr: 'Avis de cyclone de classe II' });
});

test('levels are frozen and levelInfo looks them up', () => {
  assert.ok(Object.isFrozen(CYCLONE_LEVELS.class_2.name));
  assert.ok(Object.isFrozen(CYCLONE_LEVELS.class_2.headline));
  assert.equal(levelInfo('rain', 'heavy'), RAIN_LEVELS.heavy);
  assert.equal(levelInfo('cyclone', 'class_9'), null);
  assert.equal(levelInfo('swell', 'heavy'), null);
});
