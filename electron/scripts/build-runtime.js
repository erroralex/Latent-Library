/**
 * @file build-runtime.js
 * @description Builds electron/runtime, which electron-builder ships: a Java runtime for this
 * platform, the extracted backend jar and its class data archive. Build the jar first.
 */
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const {execFileSync} = require('node:child_process');
const {jvmArgs, pinJarTimestamps} = require('../backend-process');

const electronDir = path.join(__dirname, '..');
const backendJar = path.join(electronDir, '..', 'backend', 'target', 'backend.jar');
const runtimeDir = path.join(electronDir, 'runtime');
const appDir = path.join(runtimeDir, 'app');
const appJar = path.join(appDir, 'backend.jar');

/** The names ONNX Runtime gives its native library folders. */
const ONNX_PLATFORMS = {
    'win32-x64': 'win-x64',
    'linux-x64': 'linux-x64',
    'linux-arm64': 'linux-aarch64',
    'darwin-x64': 'osx-x64',
    'darwin-arm64': 'osx-aarch64'
};

function jdkTool(name) {
    return process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', name) : name;
}

function run(command, args, options = {}) {
    execFileSync(command, args, {stdio: 'inherit', ...options});
}

const platform = ONNX_PLATFORMS[`${process.platform}-${process.arch}`];
if (!platform) throw new Error(`Unsupported platform: ${process.platform}-${process.arch}`);
if (!fs.existsSync(backendJar)) throw new Error(`Build the backend first: ${backendJar} is missing`);

fs.rmSync(runtimeDir, {recursive: true, force: true});

// java.se keeps every standard module, which prevents ClassNotFoundExceptions. The modules are
// left uncompressed, because the zip compresses them anyway and Java loads them faster.
run(jdkTool('jlink'), ['--add-modules', 'java.se,jdk.unsupported,jdk.crypto.ec', '--output', runtimeDir,
    '--strip-debug', '--no-man-pages', '--no-header-files', '--compress=zip-0', '--generate-cds-archive']);

run(jdkTool('java'), ['-Djarmode=tools', '-jar', backendJar, 'extract', '--destination', appDir]);

const libDir = path.join(appDir, 'lib');
const onnxJar = fs.readdirSync(libDir).find((name) => /^onnxruntime-.*\.jar$/.test(name));
if (!onnxJar) throw new Error(`No ONNX Runtime jar in ${libDir}`);
run(jdkTool('java'), [path.join(__dirname, 'StripNatives.java'), path.join(libDir, onnxJar), platform]);

// Before the training run: the archive records each jar's time.
pinJarTimestamps(appJar);

// The training run starts the backend once, on an empty data folder, and exits when it is up.
const dataDir = fs.mkdtempSync(path.join(os.tmpdir(), 'latent-training-'));
try {
    // Classes that cannot be archived are listed as warnings, which only clutter the build log.
    run(path.join(runtimeDir, 'bin', 'java'), ['-XX:ArchiveClassesAtExit=app.jsa',
        '-Xlog:cds=error,cds+dynamic=error', '-Dspring.context.exit=onRefresh',
        ...jvmArgs(appJar, appDir), `--app.data.dir=${dataDir}`], {cwd: appDir});
} finally {
    fs.rmSync(dataDir, {recursive: true, force: true});
}
if (!fs.existsSync(path.join(appDir, 'app.jsa'))) throw new Error('The class data archive was not written');
