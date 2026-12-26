<?php
// Gives a phone its own sending key: POST {"code": <one-time code>}, header "X-Ping-Token: <new key>".
// The phone makes the key; only its hash is stored. Repeating the call with the same key is fine, so a
// lost answer does no harm. The invitation is <site>/ping-data/invite.json, see server/invite.sh.
declare(strict_types=1);

require __DIR__ . '/common.php';

require_method('POST');
$in = json_body();
$code = $in['code'] ?? null;
$key = $_SERVER['HTTP_X_PING_TOKEN'] ?? '';
if (!is_string($code) || !preg_match('/\A[0-9a-f]{32}\z/', $code)) {
    respond(400, ['error' => 'invalid code']);
}
if (!preg_match('/\A[0-9a-f]{64}\z/', $key)) {
    respond(400, ['error' => 'invalid key']);
}

$file = DATA_DIR . '/invite.json';
$invite = is_file($file) ? json_decode((string) file_get_contents($file), true) : null;
$codeHash = hash('sha256', $code);
if (!is_array($invite) || !is_string($invite['code'] ?? null) || !is_int($invite['expires'] ?? null)
    || !valid_device($invite['device'] ?? null) || !hash_equals($invite['code'], $codeHash)) {
    respond(403, ['error' => 'unknown code']);
}
$device = $invite['device'];
$keyHash = hash('sha256', $key);

try {
    $db = database();
    // Takes the write lock first: of two phones with the same code, only one gets in.
    $db->exec('BEGIN IMMEDIATE');
    $query = $db->prepare('SELECT key_hash, code_hash FROM senders WHERE device = ?');
    $query->execute([$device]);
    $row = $query->fetch();
    $query->closeCursor();
    $used = $row !== false && $row['code_hash'] === $codeHash;
    $error = match (true) {
        $used && $row['key_hash'] !== $keyHash => [409, 'code already used'],
        !$used && $invite['expires'] < time() => [410, 'code expired'],
        default => null,
    };
    if ($error === null && !$used) {
        $db->prepare('INSERT OR REPLACE INTO senders (device, key_hash, code_hash, setup, setup_at)
            VALUES (?, ?, ?, ?, ?)')->execute([$device, $keyHash, $codeHash, SETUP_STEPS[0], time()]);
    }
    $db->exec('COMMIT');
} catch (Throwable $e) {
    error_log('ping: ' . $e->getMessage());
    respond(500, ['error' => 'could not store the key']);
}
if ($error !== null) {
    respond($error[0], ['error' => $error[1]]);
}
respond(200, ['ok' => true, 'device' => $device]);
