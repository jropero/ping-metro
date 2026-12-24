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
