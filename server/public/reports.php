<?php
// Reads reports back: GET, header "X-Ping-Token: <PING_READ_TOKEN or guest key>". See README.md.
// Also deletes old ones: called once a day (cleanup.yml) in case the phone goes silent.
declare(strict_types=1);

require __DIR__ . '/common.php';

/** With less than this, a phone's usual shakes are not known yet and every knock counts. */
const USUAL_MIN_DAYS = 5;
const USUAL_MIN_REPORTS = 20;
/**
 * For apps before 0.12, which cannot choose it: a knock over this always counts, so that rough use never
 * hides a fall. Just under 4 g, the most that a sensor with that range reads along one axis.
 */
const ALWAYS_KNOCK = 3900;
/** How long knocks stay in the latest. */
const KNOCK_SHOWN_SECS = 86400;
const MAX_RANGE_SECS = 32 * 86400;
const COLUMNS = 'id, at, received_at, lat, lon, accuracy, battery, charging, steps,
    plugged, moved, unlocks, screen_secs, version, knock, knock_at,
    motion_secs, motion_avg, motion_peak, jolts';

/** Unix seconds from the query string. */
function seconds(string $name): int
{
    $value = filter_var($_GET[$name] ?? null, FILTER_VALIDATE_INT, ['options' => ['min_range' => 0]]);
    if (!is_int($value)) {
        respond(400, ['error' => "invalid $name"]);
    }
    return $value;
}

function report(array $row): array
{
    foreach (['charging', 'plugged', 'moved'] as $flag) {
        $row[$flag] = $row[$flag] === null ? null : (bool) $row[$flag];
    }
    return $row;
}

/**
 * The shake, in thousandths of g, that only 1 in 20 reports of this phone goes over ("high" in the app's
 * Baseline); null while unknown. Worked out each time from the last 7 days, never stored.
 */
function usual_shake(PDO $db, string $device): ?int
{
    $query = $db->prepare(
        "SELECT motion_peak, date(at, 'unixepoch') AS day FROM reports
         WHERE device = ? AND motion_peak IS NOT NULL ORDER BY motion_peak"
    );
    $query->execute([$device]);
    $rows = $query->fetchAll();
    $days = count(array_unique(array_column($rows, 'day')));
    if ($days < USUAL_MIN_DAYS || count($rows) < USUAL_MIN_REPORTS) {
        return null;
    }
    return $rows[(int) ceil(count($rows) * 0.95) - 1]['motion_peak'];
}

require_method('GET');
$only = require_reader();

$history = $_GET !== [];
if ($history) {
    $device = $_GET['device'] ?? null;
    if (!valid_device($device)) {
        respond(400, ['error' => 'invalid device']);
    }
    if ($only !== null && $device !== $only) {
        respond(403, ['error' => 'this key cannot read that device']);
    }
    $from = seconds('from');
    $to = seconds('to');
    if ($to <= $from || $to - $from > MAX_RANGE_SECS) {
        respond(400, ['error' => 'invalid range']);
    }
}

if (!is_file(DATA_DIR . '/ping.sqlite')) {
    respond(200, ['now' => time()] + ($history ? ['reports' => []] : ['latest' => [], 'setup' => []]));
}

try {
    $db = database();
    delete_old_reports($db);
    if ($history) {
        $query = $db->prepare(
            'SELECT ' . COLUMNS . ' FROM reports WHERE device = ? AND at >= ? AND at < ? ORDER BY at, received_at'
        );
        $query->bindValue(1, $device);
        $query->bindValue(2, $from, PDO::PARAM_INT);
        $query->bindValue(3, $to, PDO::PARAM_INT);
        $query->execute();
        $body = ['reports' => array_map(report(...), $query->fetchAll())];
    } else {
        $newest = ' FROM reports WHERE device = ? %s ORDER BY at DESC, received_at DESC, rowid DESC LIMIT 1';
        $any = $db->prepare('SELECT ' . COLUMNS . sprintf($newest, ''));
        $located = $db->prepare('SELECT ' . COLUMNS . sprintf($newest, 'AND lat IS NOT NULL'));
        $knocked = $db->prepare(
            'SELECT knock_at AS at, knock AS mg FROM reports WHERE device = ? AND knock_at > ? ORDER BY knock_at DESC'
        );
        $latest = [];
        foreach ($db->query('SELECT DISTINCT device FROM reports ORDER BY device')->fetchAll() as $row) {
            if ($only !== null && $row['device'] !== $only) {
                continue;
            }
            $any->execute([$row['device']]);
            $located->execute([$row['device']]);
            $position = $located->fetch();
            $knocked->execute([$row['device'], time() - KNOCK_SHOWN_SECS]);
            $knocks = $knocked->fetchAll();
            $usual = usual_shake($db, $row['device']);
            $limit = min(ALWAYS_KNOCK, $usual ?? 0);
            $latest[] = [
                'device' => $row['device'],
                'report' => report($any->fetch()),
                'position' => $position === false ? null : report($position),
                'knock' => array_values(array_filter($knocks, fn(array $k): bool => $k['mg'] > $limit))[0] ?? null,
                'knocks' => $knocks,
                'usual_shake' => $usual,
            ];
            $any->closeCursor();
            $located->closeCursor();
        }
        $setup = $db->query(
            'SELECT device, setup AS step, setup_at AS at FROM senders WHERE setup IS NOT NULL ORDER BY device'
        )->fetchAll();
        if ($only !== null) {
            $setup = array_values(array_filter($setup, fn(array $row): bool => $row['device'] === $only));
        }
        $body = ['latest' => $latest, 'setup' => $setup];
    }
} catch (Throwable $e) {
    error_log('ping: ' . $e->getMessage());
    respond(500, ['error' => 'could not read the reports']);
}

respond(200, ['now' => time()] + $body);
