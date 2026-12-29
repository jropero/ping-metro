<?php
// Shared by the other files; does nothing when requested directly.
//
// Data lives outside the web root, two levels above this folder:
//   <site>/public_html/ping/              this folder
//   <site>/ping-data/token.sha256         SHA-256 of PING_TOKEN (sending, any device), written by the
//                                         deploy; empty when only per-phone keys are in use
//   <site>/ping-data/read-token.sha256    SHA-256 of PING_READ_TOKEN (reading), idem
//   <site>/ping-data/guest.json          the reading key that shows one phone only, idem; empty when
//                                         there is none (see server/guest.sh)
//   <site>/ping-data/invite.json          the current invitation, idem (see claim.php)
//   <site>/ping-data/ping.sqlite          reports and per-phone keys, created when first needed
declare(strict_types=1);

ini_set('display_errors', '0');

define('DATA_DIR', dirname(__DIR__, 2) . '/ping-data');

/** Nothing is kept longer than this. */
const KEEP_SECS = 7 * 86400;

const MAX_BODY_BYTES = 8192;

/** What a phone being set up may still be missing, in the order it asks. */
const SETUP_STEPS = ['location', 'activity', 'notifications', 'background', 'battery'];

function respond(int $status, array $body): never
{
    http_response_code($status);
    header('Content-Type: application/json');
    header('Cache-Control: no-store');
    echo json_encode($body);
    exit;
}

function require_method(string $method): void
{
    if (($_SERVER['REQUEST_METHOD'] ?? '') !== $method) {
        header("Allow: $method");
        respond(405, ['error' => "use $method"]);
    }
}

/** The body as a JSON object. */
function json_body(int $maxBytes = MAX_BODY_BYTES): array
{
    $raw = (string) file_get_contents('php://input', false, null, 0, $maxBytes + 1);
    if (strlen($raw) > $maxBytes) {
        respond(413, ['error' => 'body too large']);
    }
    $in = json_decode($raw, true, 4);
    if (!is_array($in) || ($in !== [] && array_is_list($in))) {
        respond(400, ['error' => 'body must be a JSON object']);
    }
    return $in;
}

function valid_device(mixed $device): bool
{
    return is_string($device) && preg_match('/\A[a-z0-9-]{1,32}\z/', $device) === 1;
}

/** The SHA-256 in a file of DATA_DIR, or null. */
function stored_hash(string $hashFile): ?string
{
    $file = DATA_DIR . "/$hashFile";
    $hash = is_file($file) ? trim((string) file_get_contents($file)) : '';
    return preg_match('/^[0-9a-f]{64}$/', $hash) ? $hash : null;
}

/** The device whose own key this is, or null for the shared PING_TOKEN, which may send as any. */
function require_sender(): ?string
{
    $hash = hash('sha256', $_SERVER['HTTP_X_PING_TOKEN'] ?? '');
    $shared = stored_hash('token.sha256');
    if ($shared !== null && hash_equals($shared, $hash)) {
        return null;
    }
    // A request without a valid key must not create the database.
    if (is_file(DATA_DIR . '/ping.sqlite')) {
        try {
            $query = database()->prepare('SELECT device FROM senders WHERE key_hash = ?');
            $query->execute([$hash]);
            $device = $query->fetchColumn();
        } catch (Throwable $e) {
            error_log('ping: ' . $e->getMessage());
            respond(500, ['error' => 'could not check the key']);
        }
        if ($device !== false) {
            return $device;
        }
    } elseif ($shared === null) {
        error_log('ping: no sending key yet');
        respond(503, ['error' => 'not configured']);
    }
    respond(401, ['error' => 'bad token']);
}

function require_token(string $hashFile): void
{
    $expected = stored_hash($hashFile);
    if ($expected === null) {
        error_log("ping: $hashFile is missing or malformed");
        respond(503, ['error' => 'not configured']);
    }
    if (!hash_equals($expected, hash('sha256', $_SERVER['HTTP_X_PING_TOKEN'] ?? ''))) {
        respond(401, ['error' => 'bad token']);
    }
}

/** Null for PING_READ_TOKEN, which reads every phone, or the only device a guest key may read. */
function require_reader(): ?string
{
    $file = DATA_DIR . '/guest.json';
    $guest = is_file($file) ? json_decode((string) file_get_contents($file), true) : null;
    if (
        is_array($guest) && is_string($guest['key'] ?? null) && valid_device($guest['device'] ?? null)
        && hash_equals($guest['key'], hash('sha256', $_SERVER['HTTP_X_PING_TOKEN'] ?? ''))
    ) {
        return $guest['device'];
    }
    require_token('read-token.sha256');
    return null;
}

/** Opens the database, creating it or adding the columns an older version lacks. */
function database(): PDO
{
    umask(0077);
    $db = new PDO('sqlite:' . DATA_DIR . '/ping.sqlite', null, null, [
        PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION,
        PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC,
        PDO::ATTR_TIMEOUT => 5,
    ]);
    // Overwrite deleted rows instead of leaving them readable in the file.
    $db->exec('PRAGMA secure_delete = ON');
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
    $existing = array_column($db->query('PRAGMA table_info(reports)')->fetchAll(), 'name');
    foreach (array_diff(['plugged', 'moved', 'unlocks', 'screen_secs', 'version', 'knock', 'knock_at',
        'motion_secs', 'motion_avg', 'motion_peak', 'jolts'], $existing) as $column) {
        $db->exec("ALTER TABLE reports ADD COLUMN $column INTEGER");
    }
    // One key per phone. code_hash is the invitation it came from, which cannot be used again.
    $db->exec('CREATE TABLE IF NOT EXISTS senders (
        device    TEXT PRIMARY KEY,
        key_hash  TEXT NOT NULL,
        code_hash TEXT NOT NULL,
        setup     TEXT,
        setup_at  INTEGER
    )');
    $db->exec('CREATE TABLE IF NOT EXISTS log (
        device TEXT NOT NULL,
        at     INTEGER NOT NULL,
        text   TEXT NOT NULL,
        UNIQUE (device, at, text)
    )');
    return $db;
}

function delete_old_reports(PDO $db): void
{
    $db->prepare('DELETE FROM reports WHERE at < ?')->execute([time() - KEEP_SECS]);
    $db->prepare('DELETE FROM log WHERE at < ?')->execute([time() - KEEP_SECS]);
    $db->prepare('UPDATE senders SET setup = NULL, setup_at = NULL WHERE setup_at < ?')
        ->execute([time() - KEEP_SECS]);
}
