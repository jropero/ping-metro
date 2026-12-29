<?php
// Receives one report from the phone: POST, JSON body, header "X-Ping-Token: <token>".
// (Not "Authorization": some shared hosts strip it before PHP sees it.)
declare(strict_types=1);

require __DIR__ . '/common.php';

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

/** Optional true/false, as SQLite stores it; null when absent. */
function flag(array $in, string $field): ?int
{
    $v = $in[$field] ?? null;
    if ($v !== null && !is_bool($v)) {
        invalid($field);
    }
    return $v === null ? null : (int) $v;
}

require_method('POST');
$owner = require_sender();
$in = json_body();

$device = $in['device'] ?? null;
if (!valid_device($device)) {
    invalid('device');
}
if ($owner !== null && $owner !== $device) {
    respond(401, ['error' => 'this key belongs to another device']);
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
$charging = flag($in, 'charging');
$plugged = flag($in, 'plugged');
$moved = flag($in, 'moved');
$unlocks = integer($in, 'unlocks', 0, 100000);
$screenSecs = integer($in, 'screen_secs', 0, 7 * 86400);
$version = integer($in, 'version', 1, PHP_INT_MAX);
$knock = integer($in, 'knock', 0, 1000000);
$knockAt = integer($in, 'knock_at', 1, time() + MAX_CLOCK_AHEAD_SECS);
if (($knock === null) !== ($knockAt === null)) {
    respond(400, ['error' => 'knock and knock_at go together']);
}
$motion = [
    integer($in, 'motion_secs', 1, 7 * 86400),
    integer($in, 'motion_avg', 0, 1000000),
    integer($in, 'motion_peak', 0, 1000000),
    integer($in, 'jolts', 0, 1000000),
];
if (!in_array(count(array_filter($motion, 'is_int')), [0, 4], true)) {
    respond(400, ['error' => 'motion_secs, motion_avg, motion_peak and jolts go together']);
}

try {
    // A retry of a report that did arrive has the same id: stored once, still answered ok.
    $db = database();
    $insert = $db->prepare(
        'INSERT INTO reports
           (device, id, at, received_at, lat, lon, accuracy, battery, charging, steps,
            plugged, moved, unlocks, screen_secs, version, knock, knock_at,
            motion_secs, motion_avg, motion_peak, jolts)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
         ON CONFLICT (device, id) DO NOTHING'
    );
    $insert->execute([
        $device, $id, $at, time(), $lat, $lon, $accuracy, $battery,
        $charging, $steps, $plugged, $moved, $unlocks, $screenSecs, $version, $knock, $knockAt, ...$motion,
    ]);
    // It sends, so its setup is over.
    $db->prepare('UPDATE senders SET setup = NULL, setup_at = NULL WHERE device = ? AND setup IS NOT NULL')
        ->execute([$device]);
    delete_old_reports($db);
} catch (Throwable $e) {
    error_log('ping: ' . $e->getMessage());
    respond(500, ['error' => 'could not store the report']);
}

respond(200, ['ok' => true, 'duplicate' => $insert->rowCount() === 0]);
