// Windows only: native modules build their C++ (CMake + ninja) under node_modules/<pkg>/android/.cxx.
// From a deep checkout those paths pass the Windows path limit and ninja loops with
// "build.ninja still dirty". This moves every CMake staging directory to a short folder
// (default %USERPROFILE%\.fd-cxx, override with ANDROID_CXX_ROOT). macOS / Linux are untouched.
const os = require('os');
const path = require('path');
const { withProjectBuildGradle } = require('expo/config-plugins');

const MARKER = '// fraud-detection: short CMake staging directories';

module.exports = function withShortCxxDir(config) {
  if (process.platform !== 'win32') return config;
  const root = (process.env.ANDROID_CXX_ROOT || path.join(os.homedir(), '.fd-cxx')).replace(/\\/g, '/');
  return withProjectBuildGradle(config, (gradle) => {
    if (gradle.modResults.contents.includes(MARKER)) return gradle;
    // Must run before the React Native root plugin, which evaluates :app (and its CMake setup) at once.
    const block = `${MARKER}
subprojects { project ->
  ['com.android.library', 'com.android.application'].each { id ->
    project.plugins.withId(id) {
      project.android.externalNativeBuild.cmake.buildStagingDirectory = new File("${root}/" + project.name)
    }
  }
}
`;
    const anchor = 'apply plugin: "expo-root-project"';
    gradle.modResults.contents = gradle.modResults.contents.includes(anchor)
      ? gradle.modResults.contents.replace(anchor, `${block}${anchor}`)
      : `${gradle.modResults.contents}\n${block}`;
    return gradle;
  });
};
