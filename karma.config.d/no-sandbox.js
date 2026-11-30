// Chrome will not start as root without --no-sandbox, and the self-hosted
// Linux runner executes as root — the GitHub-hosted image ran as a normal user,
// so this never came up there. Without it the wasm tests fail with
// "Running as root without --no-sandbox is not supported".
//
// --disable-dev-shm-usage for the same environment: a container's default
// /dev/shm is 64 MB and Chrome crashes part-way through a run rather than
// failing to launch, which is the harder version of this to read.
config.set({
    // Concurrent builds on the capped fleet can delay the browser handshake.
    // Keep all assertions enabled and allow the browser time to attach.
    captureTimeout: 300000,
    browserNoActivityTimeout: 300000,
    browserDisconnectTimeout: 60000,
    browserDisconnectTolerance: 2,
    customLaunchers: {
        ChromeHeadlessNoSandbox: {
            base: 'ChromeHeadless',
            // Port 0: several runners share a machine, and the stock launcher pins 9222.
            flags: [
                '--no-sandbox',
                '--disable-dev-shm-usage',
                '--disable-gpu',
                '--remote-debugging-port=0',
            ],
        },
    },
    browsers: ['ChromeHeadlessNoSandbox'],
});
