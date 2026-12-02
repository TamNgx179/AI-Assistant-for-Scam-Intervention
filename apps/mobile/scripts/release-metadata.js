#!/usr/bin/env node
// Writes the files the /app/ download page and the in-app update check read (P23,
// docs/mobile-release.md), next to a release APK:
//   secure-shark-<versionName>-<versionCode>.apk  (copied from --apk)
//   latest.json   {versionCode, versionName, apkUrl, sha256, sizeBytes, minSupportedVersionCode, notes, publishedAt}
//   release.env   VERSION_CODE / APK_NAME / SHA256, read by deploy/scripts/publish-apk.sh
//   qr.svg        QR code of https://<host>/app/
//
//   node scripts/release-metadata.js --apk app-release.apk --out dist-apk --host 18-136-182-249.sslip.io --build 12
//
// versionName comes from package.json, minSupportedVersionCode and notes from release.json.
// Uses qrcode, already installed as a dependency of react-native-qrcode-svg.
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');

function args(argv) {
  const out = {};
  for (let i = 0; i < argv.length; i += 2) {
    if (!argv[i].startsWith('--')) throw new Error(`unexpected argument ${argv[i]}`);
    out[argv[i].slice(2)] = argv[i + 1];
  }
  return out;
}

async function main() {
  const { apk, out, host, build, now } = args(process.argv.slice(2));
  if (!apk || !out || !host || !build) {
    throw new Error('usage: release-metadata.js --apk <file> --out <dir> --host <name> --build <number>');
  }
  if (!/^[a-z0-9.-]+(:[0-9]+)?$/i.test(host)) throw new Error(`bad host ${host}`);
  const versionCode = Number(build);
  if (!Number.isInteger(versionCode) || versionCode < 1) throw new Error(`bad build number ${build}`);

  const root = path.resolve(__dirname, '..');
  const { version: versionName } = require(path.join(root, 'package.json'));
  const release = JSON.parse(fs.readFileSync(path.join(root, 'release.json'), 'utf8'));
  const minSupportedVersionCode = Number(release.minSupportedVersionCode ?? 0);
  if (!Number.isInteger(minSupportedVersionCode) || minSupportedVersionCode < 0 || minSupportedVersionCode > versionCode) {
    throw new Error(`release.json minSupportedVersionCode must be between 0 and ${versionCode}`);
  }
  if (!/^[0-9A-Za-z.]+$/.test(versionName)) throw new Error(`bad versionName ${versionName}`);

  fs.mkdirSync(out, { recursive: true });
  const apkName = `secure-shark-${versionName}-${versionCode}.apk`;
  const target = path.join(out, apkName);
  fs.copyFileSync(apk, target);
  const bytes = fs.readFileSync(target);
  const sha256 = crypto.createHash('sha256').update(bytes).digest('hex');
  const base = `https://${host}/app/`;

  const latest = {
    versionCode,
    versionName,
    apkUrl: base + apkName,
    sha256,
    sizeBytes: bytes.length,
    minSupportedVersionCode,
    notes: String(release.notes ?? '').slice(0, 500),
    publishedAt: now ?? new Date().toISOString().replace(/\.\d{3}Z$/, 'Z'),
  };
  fs.writeFileSync(path.join(out, 'latest.json'), `${JSON.stringify(latest, null, 2)}\n`);
  fs.writeFileSync(path.join(out, 'release.env'), `VERSION_CODE=${versionCode}\nAPK_NAME=${apkName}\nSHA256=${sha256}\n`);

  const QRCode = require(require.resolve('qrcode', { paths: [root] }));
  const svg = await QRCode.toString(base, { type: 'svg', errorCorrectionLevel: 'M', margin: 1, color: { dark: '#0B1B3F', light: '#FFFFFF' } });
  fs.writeFileSync(path.join(out, 'qr.svg'), svg);

  console.log(`${apkName} ${sha256} ${bytes.length} bytes, minSupportedVersionCode ${minSupportedVersionCode}`);
}

main().catch((error) => {
  console.error(error.message);
  process.exit(1);
});
