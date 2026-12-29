/**
 * Official weather warning levels used by the Mauritius Meteorological
 * Services (MMS), with our own short, driving-focused texts.
 *
 * severity follows CAP 1.2 (Minor | Moderate | Severe | Extreme).
 * drivingImpact tells the app how loudly to warn: 'none' | 'caution' | 'avoid' | 'stay_home'.
 * name is the warning on its own ("Cyclone warning Class II"), for text such
 * as "No longer in force: …". headline defaults to name + "in force".
 * The name, headline and advice wording is ours; the official bulletin is
 * linked by sourceUrl.
 */

const name = (en, fr) => ({ en, fr });
const inForce = (n) => ({ en: `${n.en} in force`, fr: `${n.fr} en vigueur` });

const freeze = (levels) => {
  for (const level of Object.values(levels)) {
    level.headline ??= inForce(level.name);
    Object.freeze(level.name);
    Object.freeze(level.headline);
    Object.freeze(level.advice);
    Object.freeze(level);
  }
  return Object.freeze(levels);
};

export const CYCLONE_LEVELS = freeze({
  class_1: {
    severity: 'Moderate',
    drivingImpact: 'none',
    name: name('Cyclone warning Class I', 'Avis de cyclone de classe I'),
    advice: {
      en: 'Roads are open as usual. Fill up the tank and get supplies now, before a possible Class II.',
      fr: 'Les routes sont ouvertes normalement. Faites le plein et vos provisions dès maintenant, avant un éventuel passage en classe II.',
    },
  },
  class_2: {
    severity: 'Severe',
    drivingImpact: 'caution',
    name: name('Cyclone warning Class II', 'Avis de cyclone de classe II'),
    advice: {
      en: 'Expect heavy traffic as people head home. Finish your trips early and avoid coastal roads.',
      fr: 'Attendez-vous à des embouteillages : beaucoup rentrent chez eux. Terminez vos trajets tôt et évitez les routes côtières.',
    },
  },
  class_3: {
    severity: 'Extreme',
    drivingImpact: 'avoid',
    name: name('Cyclone warning Class III', 'Avis de cyclone de classe III'),
    advice: {
      en: 'Avoid all non-essential travel. Get home or to a shelter now and keep off flood-prone roads.',
      fr: 'Évitez tout déplacement non essentiel. Rentrez chez vous ou rejoignez un centre de refuge dès maintenant, et évitez les routes inondables.',
    },
  },
  class_4: {
    severity: 'Extreme',
    drivingImpact: 'stay_home',
    name: name('Cyclone warning Class IV', 'Avis de cyclone de classe IV'),
    advice: {
      en: 'Do not drive. Gusts above 120 km/h are hitting the island. Stay indoors until the warning ends.',
      fr: 'Ne prenez pas la route. Des rafales de plus de 120 km/h frappent l’île. Restez à l’abri jusqu’à la fin de l’avis.',
    },
  },
  termination: {
    severity: 'Minor',
    drivingImpact: 'caution',
    name: name('End of cyclone warnings', 'Fin des avis de cyclone'),
    headline: { en: 'Cyclone warnings lifted', fr: 'Fin des avis de cyclone' },
    advice: {
      en: 'Warnings are lifted, but roads may still be blocked. Go out only if you need to, drive slowly and watch for fallen trees, power lines, debris and flooded roads.',
      fr: 'Les avis sont levés, mais des routes peuvent encore être bloquées. Ne sortez qu’en cas de besoin, roulez doucement et attention aux arbres et câbles électriques tombés, aux débris et aux routes inondées.',
    },
  },
});

export const RAIN_LEVELS = freeze({
  heavy: {
    severity: 'Severe',
    drivingImpact: 'caution',
    name: name('Heavy rain warning', 'Avis de fortes pluies'),
    advice: {
      en: 'Slow down and keep your distance. Expect water on low-lying roads and poor visibility.',
      fr: 'Ralentissez et gardez vos distances. Attendez-vous à de l’eau sur les routes en zone basse et à une visibilité réduite.',
    },
  },
  torrential: {
    severity: 'Extreme',
    drivingImpact: 'avoid',
    name: name('Torrential rain warning', 'Avis de pluies torrentielles'),
    advice: {
      en: 'Avoid non-essential travel. Never drive through flooded roads, bridges or fords, and keep away from rivers.',
      fr: 'Évitez les trajets non essentiels. Ne traversez jamais une route, un pont ou un radier inondés, et éloignez-vous des rivières.',
    },
  },
});

/** Ordering used to tell an upgrade from a downgrade. termination ranks lowest. */
export const LEVEL_RANK = Object.freeze({
  termination: 0,
  class_1: 1,
  class_2: 2,
  class_3: 3,
  class_4: 4,
  heavy: 1,
  torrential: 2,
});

export function levelInfo(kind, level) {
  const table = kind === 'cyclone' ? CYCLONE_LEVELS : kind === 'rain' ? RAIN_LEVELS : null;
  return (table && table[level]) || null;
}
