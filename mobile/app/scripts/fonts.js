// The type of the desktop program, taken from its sources: one copy in the repository.
// Run by `npm install` (postinstall), so that assets/fonts exists before the app is built.
const fs = require('fs');
const path = require('path');

const from = path.join(__dirname, '..', '..', '..', 'src', 'main', 'resources', 'com', 'warehousecube', 'ui', 'fonts');
const to = path.join(__dirname, '..', 'assets', 'fonts');
fs.mkdirSync(to, { recursive: true });
for (const name of ['Geist-Regular.ttf', 'Geist-Medium.ttf', 'GeistTnum-Medium.ttf', 'OFL.txt']) {
  fs.copyFileSync(path.join(from, name), path.join(to, name));
}
