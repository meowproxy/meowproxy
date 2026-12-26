// Make windows/ self-contained for electron-builder.
//
// The canonical core modules live in ../core and the logo in ../logo.png,
// but the packaged app must not reference anything outside windows/.
// This script copies them in:
//   ../core/*.js        -> windows/core/           (main process require)
//   ../core/{parser,subscription,rules}.js
//                       -> windows/renderer/core/  (renderer <script> tags)
//   ../logo.png         -> windows/logo.png        (tray icon)
//                       -> windows/renderer/logo.png (UI <img>)
// Run via `npm run prepare`; `npm run dist` runs it first (predist).
// The copies are generated files (gitignored) and are overwritten on
// every run, so edit ../core, never the copies.
"use strict";

const fs = require("fs");
const path = require("path");

const windowsDir = path.resolve(__dirname, "..");
const repoRoot = path.resolve(windowsDir, "..");
const coreSrc = path.join(repoRoot, "core");
const logoSrc = path.join(repoRoot, "logo.png");

function copyFile(src, dest) {
  fs.mkdirSync(path.dirname(dest), { recursive: true });
  fs.copyFileSync(src, dest);
  console.log(`prepare: ${path.relative(repoRoot, src)} -> ${path.relative(repoRoot, dest)}`);
}

function main() {
  if (fs.existsSync(coreSrc)) {
    const coreDest = path.join(windowsDir, "core");
    for (const name of fs.readdirSync(coreSrc)) {
      if (!name.endsWith(".js")) continue;
      copyFile(path.join(coreSrc, name), path.join(coreDest, name));
    }
    for (const name of ["parser.js", "subscription.js", "rules.js"]) {
      copyFile(
        path.join(coreSrc, name),
        path.join(windowsDir, "renderer", "core", name)
      );
    }
  } else if (fs.existsSync(path.join(windowsDir, "core", "parser.js"))) {
    console.log("prepare: ../core not found, keeping existing windows/core copies");
  } else {
    throw new Error("prepare: ../core not found and no windows/core copies exist");
  }

  if (fs.existsSync(logoSrc)) {
    copyFile(logoSrc, path.join(windowsDir, "logo.png"));
    copyFile(logoSrc, path.join(windowsDir, "renderer", "logo.png"));
  } else if (!fs.existsSync(path.join(windowsDir, "logo.png"))) {
    throw new Error("prepare: ../logo.png not found and no windows/logo.png exists");
  } else {
    console.log("prepare: ../logo.png not found, keeping existing logo copies");
  }

  const icon = path.join(windowsDir, "build", "icon.ico");
  if (!fs.existsSync(icon)) {
    console.warn("prepare: WARNING windows/build/icon.ico missing; " +
      "electron-builder will fall back to the default icon");
  }
}

main();
