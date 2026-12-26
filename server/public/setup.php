<?php
// A phone being set up says which step is pending: POST {"step": …}, header "X-Ping-Token: <its key>".
// The viewer shows it until the first report arrives.
declare(strict_types=1);

require __DIR__ . '/common.php';

require_method('POST');
$device = require_sender();
$step = json_body()['step'] ?? null;
if ($device === null || !in_array($step, SETUP_STEPS, true)) {
    respond(400, ['error' => $device === null ? 'the shared token has no setup' : 'invalid step']);
}
try {
    database()->prepare('UPDATE senders SET setup = ?, setup_at = ? WHERE device = ?')
        ->execute([$step, time(), $device]);
} catch (Throwable $e) {
    error_log('ping: ' . $e->getMessage());
    respond(500, ['error' => 'could not store the step']);
}
respond(200, ['ok' => true]);
