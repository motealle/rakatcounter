<?php
declare(strict_types=1);

header('Content-Type: application/json; charset=utf-8');
header('Cache-Control: no-store');
header('X-Content-Type-Options: nosniff');

function reply(int $status, array $body): void {
    http_response_code($status);
    echo json_encode($body);
    exit;
}

if (($_SERVER['REQUEST_METHOD'] ?? '') !== 'POST') {
    header('Allow: POST');
    reply(405, ['error' => 'post_required']);
}

$raw = file_get_contents('php://input', false, null, 0, 8193);
$input = is_string($raw) && strlen($raw) <= 8192 ? json_decode($raw, true) : null;
if (!is_array($input)) reply(400, ['error' => 'invalid_json']);
$id = $input['id'] ?? null;
$version = $input['version'] ?? null;
$kind = $input['kind'] ?? null;
if (!is_string($id) || !preg_match('/\A[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\z/', $id)
    || !is_string($version) || !preg_match('/\A[0-9]{2}\z/', $version)) {
    reply(422, ['error' => 'invalid_event']);
}

$event = ['id' => $id, 'kind' => $kind, 'version' => $version, 'received' => gmdate('Y-m-d\TH:i:s\Z')];
if ($kind === 'feedback') {
    $rating = $input['rating'] ?? null;
    $text = $input['text'] ?? null;
    if (!is_int($rating) || $rating < 1 || $rating > 5 ||
        !is_string($text) || strlen($text) > 5600 || !preg_match('//u', $text)) {
        reply(422, ['error' => 'invalid_feedback']);
    }
    $event['rating'] = $rating;
    $event['text'] = trim($text);
    $source = $input['source'] ?? 'settings';
    $event['source'] = $source === 'session' ? 'session' : 'settings';
} elseif ($kind === 'diagnostic') {
    $ranges = ['target' => [2, 4], 'completed' => [0, 4], 'moves' => [0, 24],
        'voice_matches' => [0, 3000], 'seconds' => [0, 3000], 'android' => [26, 199]];
    foreach ($ranges as $field => $range) {
        $value = $input[$field] ?? null;
        if (!is_int($value) || $value < $range[0] || $value > $range[1]) {
            reply(422, ['error' => 'invalid_diagnostic']);
        }
        $event[$field] = $value;
    }
    $model = $input['model'] ?? null;
    $finished = $input['finished'] ?? null;
    if (!is_string($model) || strlen($model) > 320 || !is_bool($finished)
        || $event['completed'] > $event['target']) {
        reply(422, ['error' => 'invalid_diagnostic']);
    }
    $event['model'] = $model;
    $event['finished'] = $finished;
} elseif ($kind === 'timeline') {
    // خط‌زمان فنی فشرده: فقط آرایه‌های عددی با طول و دامنهٔ محدود؛ هیچ متن آزادی ذخیره نمی‌شود.
    $ranges = ['target' => [2, 4], 'completed' => [0, 4], 'seconds' => [0, 3000], 'android' => [26, 199]];
    foreach ($ranges as $field => $range) {
        $value = $input[$field] ?? null;
        if (!is_int($value) || $value < $range[0] || $value > $range[1]) reply(422, ['error' => 'invalid_timeline']);
        $event[$field] = $value;
    }
    $finished = $input['finished'] ?? null;
    if (!is_bool($finished) || $event['completed'] > $event['target']) reply(422, ['error' => 'invalid_timeline']);
    $event['finished'] = $finished;
    $shapes = ['health' => [1, 6, 6], 'vis' => [80, 11, 11], 'fus' => [70, 4, 4], 'snd' => [40, 2, 2]];
    foreach ($shapes as $field => [$maxRows, $minWidth, $maxWidth]) {
        $rows = $input[$field] ?? null;
        if (!is_array($rows) || count($rows) > $maxRows) reply(422, ['error' => 'invalid_timeline']);
        if ($field === 'health') $rows = [$rows];
        $clean = [];
        foreach ($rows as $row) {
            if (!is_array($row) || count($row) !== $maxWidth) reply(422, ['error' => 'invalid_timeline']);
            foreach ($row as $cell) {
                if (!is_int($cell) || $cell < 0 || $cell > 1000000) reply(422, ['error' => 'invalid_timeline']);
            }
            $clean[] = array_values($row);
        }
        $event[$field] = $field === 'health' ? $clean[0] : $clean;
    }
} elseif ($kind !== 'probe') {
    reply(422, ['error' => 'invalid_kind']);
}

$folder = __DIR__ . '/feedback-store';
if (!is_dir($folder) || !is_writable($folder)) reply(503, ['error' => 'storage_unavailable']);
$guard = "<?php http_response_code(404); exit; __halt_compiler();\n";
$address = (string) ($_SERVER['REMOTE_ADDR'] ?? 'none');
$bucket = substr(hash('sha256', gmdate('Y-m-d') . '|' . $address), 0, 2);
$limitFolder = $folder . '/limits';
if (!is_dir($limitFolder) && !@mkdir($limitFolder, 0750) && !is_dir($limitFolder)) {
    reply(503, ['error' => 'storage_unavailable']);
}
$limit = @fopen($limitFolder . "/bucket-$bucket.php", 'c+');
if ($limit === false || !flock($limit, LOCK_EX)) reply(503, ['error' => 'storage_unavailable']);
$rate = stream_get_contents($limit);
$window = (string) intdiv(time(), 60);
$previous = explode(':', substr((string) $rate, strlen($guard)));
$count = ($previous[0] ?? '') === $window ? (int) ($previous[1] ?? 0) : 0;
if ($count >= 25) {
    fclose($limit);
    header('Retry-After: 60');
    reply(429, ['error' => 'retry_later']);
}
rewind($limit);
ftruncate($limit, 0);
fwrite($limit, $guard . "$window:" . ($count + 1));
fclose($limit);

$path = $folder . '/events-' . gmdate('Y-m-d') . '.php';
$file = @fopen($path, 'c+');
if ($file === false || !flock($file, LOCK_EX)) reply(503, ['error' => 'storage_unavailable']);
$size = (int) fstat($file)['size'];
if ($size === 0 && fwrite($file, $guard) !== strlen($guard)) {
    fclose($file);
    reply(503, ['error' => 'storage_unavailable']);
}
rewind($file);
if (fgets($file) !== $guard) {
    fclose($file);
    reply(503, ['error' => 'invalid_storage']);
}
while (($line = fgets($file)) !== false) {
    $seen = json_decode($line, true);
    if (is_array($seen) && ($seen['id'] ?? '') === $id) {
        fclose($file);
        reply(200, ['id' => $id]);
    }
}
if ($size > 2000000) {
    fclose($file);
    reply(503, ['error' => 'daily_capacity']);
}
$line = json_encode($event, JSON_UNESCAPED_UNICODE | JSON_INVALID_UTF8_SUBSTITUTE) . "\n";
fseek($file, 0, SEEK_END);
$before = ftell($file);
$written = fwrite($file, $line);
if ($written !== strlen($line) || !fflush($file)) {
    ftruncate($file, $before);
    fclose($file);
    reply(503, ['error' => 'storage_unavailable']);
}
fclose($file);
reply(201, ['id' => $id]);
