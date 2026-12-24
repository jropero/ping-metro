<?php
// Shared by ping.php and reports.php; does nothing when requested directly.
//
// Data lives outside the web root, two levels above this folder:
//   <site>/public_html/ping/              this folder
//   <site>/ping-data/token.sha256         SHA-256 of PING_TOKEN (sending), written by the deploy
//   <site>/ping-data/read-token.sha256    SHA-256 of PING_READ_TOKEN (reading), idem
//   <site>/ping-data/ping.sqlite          created on the first valid report
declare(strict_types=1);

ini_set('display_errors', '0');

define('DATA_DIR', dirname(__DIR__, 2) . '/ping-data');

/** Nothing is kept longer than this. */
const KEEP_SECS = 7 * 86400;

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

function require_token(string $hashFile): void
{
    $file = DATA_DIR . "/$hashFile";
    $expected = is_file($file) ? trim((string) file_get_contents($file)) : '';
    if (!preg_match('/^[0-9a-f]{64}$/', $expected)) {
        error_log("ping: $hashFile is missing or malformed");
        respond(503, ['error' => 'not configured']);
    }
    if (!hash_equals($expected, hash('sha256', $_SERVER['HTTP_X_PING_TOKEN'] ?? ''))) {
        respond(401, ['error' => 'bad token']);
    }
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
    foreach (array_diff(['plugged', 'moved', 'unlocks', 'screen_secs'], $existing) as $column) {
        $db->exec("ALTER TABLE reports ADD COLUMN $column INTEGER");
    }
    return $db;
}

function delete_old_reports(PDO $db): void
{
    $db->prepare('DELETE FROM reports WHERE at < ?')->execute([time() - KEEP_SECS]);
}
