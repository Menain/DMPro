const preset = require('@vue/cli-plugin-unit-jest/presets/default/jest-preset');

module.exports = {
  ...preset,
  // view-ui-plus / @vueuse ship ESM-only builds; babel-jest must transform them for Jest,
  // and .mjs needs an explicit transform entry (the preset only registers .js/.jsx).
  transform: {
    ...preset.transform,
    '^.+\\.mjs$': preset.transform['^.+\\.jsx?$']
  },
  moduleFileExtensions: [...preset.moduleFileExtensions, 'mjs'],
  transformIgnorePatterns: ['/node_modules/(?!(?:view-ui-plus|@vueuse|vue-demi)/)']
};