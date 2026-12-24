<?php
// Receives one report from the phone: POST, JSON body, header "X-Ping-Token: <token>".
// (Not "Authorization": some shared hosts strip it before PHP sees it.)
declare(strict_types=1);

require __DIR__ . '/common.php';

const MAX_BODY_BYTES = 8192;
const MAX_CLOCK_AHEAD_SECS = 86400;

function invalid(string $field): never
{
    respond(400, ['error' => "invalid $field"]);
}

/** Optional number within a range; null when absent. */
function number(array $in, string $field, float $min, float $max): ?float
{
    $v = $in[$field] ?? null;
    if ($v === null) {
        return null;
    }
    if ((!is_int($v) && !is_float($v)) || $v < $min || $v > $max) {
        invalid($field);
    }
    return (float) $v;
}

/** Optional integer within a range; null when absent. */
function integer(array $in, string $field, int $min, int $max): ?int
{
    $v = $in[$field] ?? null;
    if ($v === null) {
        return null;
    }
    if (!is_int($v) || $v < $min || $v > $max) {
        invalid($field);
    }
    return $v;
}

function database(string $file): PDO
{
    umask(0077);
    $db = new PDO("sqlite:$file", null, null, [
        PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION,
        PDO::ATTR_TIMEOUT => 5,
    ]);
    $db->exec('CREATE TABLE IF NOT EXISTS reports (
        device      TEXT NOT NULL,
        id          TEXT NOT NULL,
        at          INTEGER NOT NULL,
        received_at INTEGER NOT NULL,
        lat         REAL,
        lon         REAL,
        accuracy    REAL,
        battery     INTEGER,
        charging    INTEGER,
        steps       INTEGER,
        PRIMARY KEY (device, id)
    )');
    $db->exec('CREATE INDEX IF NOT EXISTS reports_device_at ON reports (device, at)');
    return $db;
}

require_method('POST');
require_token('token.sha256');

$raw = (string) file_get_contents('php://input', false, null, 0, MAX_BODY_BYTES + 1);
if (strlen($raw) > MAX_BODY_BYTES) {
    respond(413, ['error' => 'body too large']);
}
$in = json_decode($raw, true, 4);
if (!is_array($in) || array_is_list($in)) {
    respond(400, ['error' => 'body must be a JSON object']);
}

$device = $in['device'] ?? null;
if (!is_string($device) || !preg_match('/\A[a-z0-9-]{1,32}\z/', $device)) {
    invalid('device');
}
$id = $in['id'] ?? null;
if (!is_string($id) || !preg_match('/\A[A-Za-z0-9-]{8,64}\z/', $id)) {
    invalid('id');
}
$at = integer($in, 'at', 1, time() + MAX_CLOCK_AHEAD_SECS) ?? invalid('at');

// No position is fine (no fix indoors): the report still proves the phone is alive.
$lat = number($in, 'lat', -90, 90);
$lon = number($in, 'lon', -180, 180);
if (($lat === null) !== ($lon === null)) {
    respond(400, ['error' => 'lat and lon go together']);
}
$accuracy = number($in, 'accuracy', 0, 1000000);
$battery = integer($in, 'battery', 0, 100);
$steps = integer($in, 'steps', 0, PHP_INT_MAX);
$charging = $in['charging'] ?? null;
if ($charging !== null && !is_bool($charging)) {
    invalid('charging');
}

try {
    // A retry of a report that did arrive has the same id: stored once, still answered ok.
    $insert = database(DATA_DIR . '/ping.sqlite')->prepare(
        'INSERT INTO reports
           (device, id, at, received_at, lat, lon, accuracy, battery, charging, steps)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
         ON CONFLICT (device, id) DO NOTHING'
    );
    $insert->execute([
        $device, $id, $at, time(), $lat, $lon, $accuracy, $battery,
        $charging === null ? null : (int) $charging, $steps,
    ]);
} catch (Throwable $e) {
    error_log('ping: ' . $e->getMessage());
    respond(500, ['error' => 'could not store the report']);
}

respond(200, ['ok' => true, 'duplicate' => $insert->rowCount() === 0]);
