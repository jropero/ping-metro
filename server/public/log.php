<?php
// The app's own log, to find out from afar why a phone went silent. Never positions, keys or what
// she does with the phone: the app does not write them (see Diary.kt).
//   POST {"device": …, "lines": [{"at": …, "text": …}]}, header "X-Ping-Token: <sending key>"
//   GET ?device=…, header "X-Ping-Token: <PING_READ_TOKEN>"
declare(strict_types=1);

require __DIR__ . '/common.php';

const MAX_LOG_BYTES = 262144;
const MAX_LINES = 200;
const MAX_TEXT_BYTES = 4000;

function checked_device(mixed $device): string
{
    if (!valid_device($device)) {
        respond(400, ['error' => 'invalid device']);
    }
    return $device;
}

if (($_SERVER['REQUEST_METHOD'] ?? '') === 'GET') {
    require_token('read-token.sha256');
    $device = checked_device($_GET['device'] ?? null);
    $lines = [];
    if (is_file(DATA_DIR . '/ping.sqlite')) {
        try {
            $db = database();
            delete_old_reports($db);
            $query = $db->prepare('SELECT at, text FROM log WHERE device = ? ORDER BY at, rowid');
            $query->execute([$device]);
            $lines = $query->fetchAll();
        } catch (Throwable $e) {
            error_log('ping: ' . $e->getMessage());
            respond(500, ['error' => 'could not read the log']);
        }
    }
    respond(200, ['now' => time(), 'lines' => $lines]);
}

require_method('POST');
$owner = require_sender();
$in = json_body(MAX_LOG_BYTES);
$device = checked_device($in['device'] ?? null);
if ($owner !== null && $owner !== $device) {
    respond(401, ['error' => 'this key belongs to another device']);
}
$lines = $in['lines'] ?? null;
if (!is_array($lines) || !array_is_list($lines) || count($lines) > MAX_LINES) {
    respond(400, ['error' => 'invalid lines']);
}
foreach ($lines as $line) {
    $at = is_array($line) ? ($line['at'] ?? null) : null;
    $text = is_array($line) ? ($line['text'] ?? null) : null;
    if (!is_int($at) || $at < 1 || $at > time() + 86400 || !is_string($text) || strlen($text) > MAX_TEXT_BYTES) {
        respond(400, ['error' => 'invalid line']);
    }
}

try {
    $db = database();
    $db->beginTransaction();
    // The phone repeats the last second it sent, and everything after a lost answer.
    $insert = $db->prepare('INSERT OR IGNORE INTO log (device, at, text) VALUES (?, ?, ?)');
    foreach ($lines as $line) {
        $insert->execute([$device, $line['at'], $line['text']]);
    }
    delete_old_reports($db);
    $db->commit();
} catch (Throwable $e) {
    error_log('ping: ' . $e->getMessage());
    respond(500, ['error' => 'could not store the log']);
}
respond(200, ['ok' => true]);
