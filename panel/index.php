<?php
// SuplaDroid panel: the server's state, backups and the log in a browser on the home network.
// Sign in with the SUPLA Cloud account of this server. Served by suplad on port 8081 when turned on.
// SPDX-License-Identifier: GPL-3.0-or-later

declare(strict_types=1);

$PREFIX = getenv('PREFIX') ?: dirname(__DIR__, 3);
$SDR = "$PREFIX/var/lib/supladroid";
$IN_APP = getenv('SUPLADROID_APP') !== false && getenv('SUPLADROID_APP') !== '';
$INCOMING = "$SDR/incoming";
const MAX_FAILS = 5;
const FAIL_WINDOW = 900;
const SESSION_IDLE = 12 * 3600;

$pl = str_starts_with(strtolower($_SERVER['HTTP_ACCEPT_LANGUAGE'] ?? ''), 'pl');
function t(string $pl, string $en): string { return $GLOBALS['pl'] ? $pl : $en; }
function h(?string $s): string { return htmlspecialchars($s ?? '', ENT_QUOTES); }

// --- session and sign-in --------------------------------------------------------------------

@mkdir("$SDR/tmp/panel-sessions", 0700, true);
session_save_path("$SDR/tmp/panel-sessions");
session_name('supladroid_panel');
session_set_cookie_params(['path' => '/', 'httponly' => true, 'samesite' => 'Strict']);
session_start();
if (isset($_SESSION['seen']) && time() - $_SESSION['seen'] > SESSION_IDLE) {
    $_SESSION = [];
}
$_SESSION['seen'] = time();
$_SESSION['csrf'] ??= bin2hex(random_bytes(16));

function fails_file(): string { return $GLOBALS['SDR'] . '/tmp/panel-fails.json'; }

function recent_fails(string $who): int {
    $all = json_decode(@file_get_contents(fails_file()) ?: '{}', true) ?: [];
    return count(array_filter($all[$who] ?? [], fn($at) => time() - $at < FAIL_WINDOW));
}

function add_fail(string $who): void {
    $all = json_decode(@file_get_contents(fails_file()) ?: '{}', true) ?: [];
    foreach ($all as $k => $times) {
        $all[$k] = array_values(array_filter($times, fn($at) => time() - $at < FAIL_WINDOW));
        if (!$all[$k]) unset($all[$k]);
    }
    $all[$who][] = time();
    file_put_contents(fails_file(), json_encode($all), LOCK_EX);
}

/** The Cloud's own database login, from the settings suplad writes for it. */
function db(): PDO {
    $env = [];
    foreach (@file($GLOBALS['SDR'] . '/cloud/.env.local', FILE_IGNORE_NEW_LINES) ?: [] as $line) {
        if (preg_match('/^([A-Z_]+)=(.*)$/', $line, $m)) $env[$m[1]] = $m[2];
    }
    return new PDO("mysql:host={$env['DATABASE_HOST']};port={$env['DATABASE_PORT']};dbname={$env['DATABASE_NAME']}",
        $env['DATABASE_USER'], $env['DATABASE_PASSWORD'], [PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION]);
}

function check_account(string $email, string $password): bool {
    $q = db()->prepare('SELECT password, enabled FROM supla_user WHERE email = ?');
    $q->execute([$email]);
    $row = $q->fetch(PDO::FETCH_ASSOC);
    return $row && $row['enabled'] && $row['password'] && password_verify($password, $row['password']);
}

// --- talking to suplad ----------------------------------------------------------------------

function suplad(array $args): array {
    global $PREFIX;
    $p = proc_open(array_merge(["$PREFIX/bin/bash", "$PREFIX/bin/suplad"], $args),
        [1 => ['pipe', 'w'], 2 => ['pipe', 'w']], $pipes);
    if (!$p) return [1, ''];
    $out = stream_get_contents($pipes[1]) . stream_get_contents($pipes[2]);
    fclose($pipes[1]);
    fclose($pipes[2]);
    return [proc_close($p), $out];
}

function state(): array {
    global $SDR, $IN_APP;
    [, $out] = suplad(['info']);
    $s = ['version' => '', 'cloud' => '', 'services' => [], 'account' => '', 'ip' => trim((string)@file_get_contents("$SDR/conf/ip"))];
    foreach (explode("\n", $out) as $line) {
        if (preg_match('/^SuplaDroid (\S+) \(Cloud (\S+)\)/', $line, $m)) [$s['version'], $s['cloud']] = [$m[1], $m[2]];
        elseif (preg_match('/^\s+(\S+)\s+(running|STOPPED)$/', $line, $m)) $s['services'][$m[1]] = $m[2] === 'running';
        elseif (preg_match('/^\s+Account:\s+(\S+)/', $line, $m)) $s['account'] = $m[1];
        elseif (preg_match('/^\s+Phone:\s+(.+)$/', $line, $m)) $s['phone'] = trim($m[1]);
        elseif (preg_match('/^\s+Storage:\s+(\d+) MB free, database (\d+) MB/', $line, $m)) $s['space'] = ['free' => (int)$m[1], 'db' => (int)$m[2], 'low' => false];
        elseif (preg_match('/^\s+Warning:.*low on space/', $line) && isset($s['space'])) $s['space']['low'] = true;
        elseif (preg_match('/^\s+Memory:\s+SuplaDroid (\d+) MB, phone (\d+) MB free of (\d+) MB/', $line, $m))
            $s['memory'] = 'SuplaDroid ' . size_text($m[1] * 1048576) . ' · ' . t('wolne ', '') . size_text($m[2] * 1048576)
                . t(' z ', ' free of ') . size_text($m[3] * 1048576);
        elseif (preg_match('/^\s+CPU:\s+SuplaDroid ([\d.]+)%/', $line, $m))
            $s['cpu'] = 'SuplaDroid ' . number_format((float)$m[1], 1, t(',', '.')) . '%';
    }
    // In Termux every suplad backup stays in the home folder (or Downloads) until someone deletes it.
    if (!$IN_APP) {
        $home = getenv('HOME') ?: '';
        $files = array_merge(glob("$home/supladroid-*.tar.gz") ?: [], glob("$home/storage/downloads/supladroid-*.tar.gz") ?: []);
        $s['backups'] = ['count' => count($files), 'bytes' => array_sum(array_map('filesize', $files))];
    }
    $phone = $IN_APP ? json_decode((string)@file_get_contents("$SDR/run/phone.json"), true) : null;
    if (is_array($phone)) $s['battery'] = ['level' => $phone['battery'] ?? null, 'charging' => !empty($phone['charging'])];
    $s['incoming'] = incoming_info();
    return $s;
}

/** Reads manifest.json, the first entry of a SuplaDroid or SuplaOS backup; null for anything else. */
function backup_info(string $file): ?array {
    $gz = @gzopen($file, 'rb');
    if (!$gz) return null;
    $header = gzread($gz, 512);
    $name = preg_replace('#^\./#', '', rtrim(substr($header, 0, 100), "\0"));
    $size = octdec(trim(substr($header, 124, 12), "\0 "));
    $body = ($name === 'manifest.json' && $size > 0 && $size < 65536) ? gzread($gz, (int)$size) : '';
    gzclose($gz);
    $m = json_decode($body, true);
    if (!is_array($m) || ($m['format'] ?? 0) !== 1) return null;
    $ours = ($m['app'] ?? '') === 'supladroid';
    if (!$ours && !in_array('supla', $m['addons'] ?? [], true)) return null;
    return ['suplaos' => !$ours, 'account' => $m['account'] ?? '', 'created' => substr($m['created'] ?? '', 0, 10),
        'cloud' => $m['cloud'] ?? ''];
}

// The same floor as suplad: 1 GB or 5% of the storage, whichever is more.
function size_text(float $bytes): string {
    [$value, $unit] = $bytes >= 1e9 ? [$bytes / 1e9, 'GB'] : ($bytes >= 1e6 ? [$bytes / 1e6, 'MB'] : [max(1, $bytes / 1e3), 'kB']);
    return number_format($value, $value < 10 ? 1 : 0, t(',', '.'), ' ') . " $unit";
}

function space_low_after(int $bytes): bool {
    global $SDR;
    $free = @disk_free_space($SDR);
    $total = @disk_total_space($SDR);
    return $free !== false && $total !== false && $free - $bytes < max(1e9, $total / 20);
}

// The Cloud version suplad installs; a backup from a newer one cannot be restored here.
function cloud_version(): string {
    global $PREFIX;
    $text = (string)@file_get_contents("$PREFIX/bin/suplad", false, null, 0, 4096);
    return preg_match('/^CLOUD_VERSION="([^"]+)"/m', $text, $m) ? $m[1] : '';
}

function incoming_info(): ?array {
    $info = json_decode((string)@file_get_contents($GLOBALS['INCOMING'] . '/info.json'), true);
    return is_file($GLOBALS['INCOMING'] . '/backup.tar.gz') && is_array($info) ? $info : null;
}

function log_file(): string {
    global $PREFIX, $SDR, $IN_APP;
    return $IN_APP ? dirname($PREFIX) . '/app.log' : "$SDR/log/supervisor.log";
}

/** The logs the panel shows, each one or more files; the first is the one the app shows too. */
function log_sets(): array {
    global $PREFIX, $SDR, $IN_APP;
    $L = "$SDR/log";
    // The Cloud writes a file a day for each kind (e-mail, http-client...): the newest day of each.
    $cloud = [];
    foreach (glob("$SDR/cloud/var/log/*.log") ?: [] as $f) {
        $kind = preg_replace('/-\d{4}-\d{2}-\d{2}\.log$/', '', basename($f));
        if (!isset($cloud[$kind]) || filemtime($f) > filemtime($cloud[$kind])) $cloud[$kind] = $f;
    }
    $sets = [
        'supladroid' => ['SuplaDroid', [log_file()]],
        'supla-server' => [t('Serwer SUPLA', 'SUPLA server'), ["$L/supla-server.log"]],
        'supla-scheduler' => [t('Harmonogramy', 'Schedules'), ["$L/supla-scheduler.log"]],
        'cloud' => ['Cloud', array_values($cloud)],
        'php-fpm' => ['PHP', ["$L/php-fpm.log"]],
        'nginx' => [t('Serwer WWW', 'Web server'), ["$L/nginx-error.log"]],
        'mariadb' => [t('Baza danych', 'Database'), array_merge(glob("$PREFIX/var/lib/mysql/*.err") ?: [], ["$L/mariadb.log"])],
        'phone-device' => [t('Telefon jako urządzenie', 'Phone as a device'), ["$L/phone-device.log"]],
    ];
    if ($IN_APP) $sets['supervisor'] = [t('Nadzór', 'Supervisor'), ["$L/supervisor.log"]];
    return array_filter($sets, fn($set) => array_filter($set[1], 'is_file'));
}

/** The last lines of a log; with several files, each under its own name. */
function log_tail(array $files, int $count): string {
    $files = array_values(array_filter($files, 'is_file'));
    $out = [];
    foreach ($files as $f) {
        $text = preg_replace("/\n{2,}/", "\n", tail_lines($f, $count));
        $out[] = count($files) > 1 ? '== ' . basename($f) . "\n" . $text : $text;
    }
    return implode("\n\n", $out);
}

function hide_emails(string $text): string {
    return preg_replace('/[\w.%+-]+@[\w-]+(\.[\w-]+)+/', '<e-mail>', $text);
}

/** The end of a file; suplad moves a long log to .1 and starts it again, so that one is read first. */
function tail_bytes(string $file, int $bytes): string {
    $text = '';
    foreach (["$file.1", $file] as $part) {
        $f = @fopen($part, 'rb');
        if (!$f) continue;
        fseek($f, max(0, filesize($part) - $bytes));
        $text .= (string)stream_get_contents($f);
        fclose($f);
    }
    return substr($text, -$bytes);
}

function tail_lines(string $file, int $count): string {
    $lines = explode("\n", rtrim(tail_bytes($file, 64 * 1024)));
    return implode("\n", array_slice($lines, -$count));
}

// --- requests -------------------------------------------------------------------------------

$who = $_SERVER['REMOTE_ADDR'] ?? '?';
$signed = !empty($_SESSION['account']);
$note = '';
$error = '';

if ($_SERVER['REQUEST_METHOD'] === 'POST') {
    $action = $_POST['action'] ?? '';
    if (!hash_equals($_SESSION['csrf'], $_POST['csrf'] ?? '')) {
        $error = t('Strona była otwarta za długo, spróbuj jeszcze raz.', 'The page was open too long, try again.');
    } elseif ($action === 'login') {
        if (recent_fails($who) >= MAX_FAILS) {
            $error = t('Za dużo nieudanych prób. Spróbuj za kwadrans.', 'Too many failed attempts. Try again in a quarter of an hour.');
        } else {
            try {
                $ok = check_account(trim($_POST['email'] ?? ''), $_POST['password'] ?? '');
            } catch (Throwable $e) {
                $ok = false;
                $error = t('Nie mogę sprawdzić konta: baza danych nie odpowiada.', 'Cannot check the account: the database does not answer.');
            }
            if ($ok) {
                session_regenerate_id(true);
                $_SESSION['account'] = trim($_POST['email']);
                $_SESSION['csrf'] = bin2hex(random_bytes(16));
                header('Location: /', true, 303);
                exit;
            }
            if (!$error) {
                add_fail($who);
                $error = t('Zły e-mail albo hasło. To samo konto co do Clouda na tym serwerze.',
                    'Wrong e-mail or password. The same account as for the Cloud on this server.');
            }
        }
    } elseif (!$signed) {
        $error = t('Najpierw się zaloguj.', 'Sign in first.');
    } elseif ($action === 'logout') {
        $_SESSION = [];
        session_destroy();
        header('Location: /', true, 303);
        exit;
    } elseif ($action === 'backup') {
        // suplad names it with the phone's local time and says where it went.
        [$rc, $out] = suplad(['backup']);
        $file = preg_match('/backup saved to (\S+)/', $out, $m) ? $m[1] : '';
        if ($rc === 0 && is_file($file)) {
            header('Content-Type: application/gzip');
            header('Content-Disposition: attachment; filename="' . basename($file) . '"');
            header('Content-Length: ' . filesize($file));
            readfile($file);
            unlink($file);
            exit;
        }
        if ($file) @unlink($file);
        $error = t('Nie udało się zrobić kopii: ', 'Could not make the backup: ') . trim($out);
    } elseif ($action === 'logs') {
        [$rc, $out] = suplad(['logs', 'pack']);
        $file = preg_match('/logs saved to (\S+)/', $out, $m) ? $m[1] : '';
        if ($rc === 0 && is_file($file)) {
            header('Content-Type: application/gzip');
            header('Content-Disposition: attachment; filename="' . basename($file) . '"');
            header('Content-Length: ' . filesize($file));
            readfile($file);
            unlink($file);
            exit;
        }
        if ($file) @unlink($file);
        $error = t('Nie udało się spakować dzienników: ', 'Could not pack the logs: ') . trim($out);
    } elseif ($action === 'issue') {
        $text = trim(mb_substr($_POST['text'] ?? '', 0, 3000));
        $nick = trim(mb_substr($_POST['nick'] ?? '', 0, 40));
        if ($text === '') {
            $error = t('Opisz najpierw, co nie działa.', 'Describe first what does not work.');
        } else {
            [$rc, $out] = suplad(array_merge(['issue', $text], $nick !== '' ? [$nick] : []));
            if ($rc === 0 && preg_match('/code (SDR-[A-Z0-9]{4})/', $out, $m)) {
                $issue = $m[1];
            } else {
                $issue_text = $text;
                $issue_nick = $nick;
                $why = trim(preg_replace('/^suplad: (error: )?/m', '', $out));
                if (str_starts_with($why, 'could not reach'))
                    $error = t('Zgłoszenie nie poszło: nie mogę połączyć się z serwerem. Czy telefon ma internet?', 'The report did not go: the server cannot be reached. Is the phone online?');
                elseif (str_starts_with($why, 'the logs are too big'))
                    $error = t('Zgłoszenie nie poszło: dzienniki są za duże. Pobierz je przyciskiem wyżej i wrzuć na forum.', 'The report did not go: the logs are too big. Download them with the button above and post them on the forum.');
                else
                    $error = t('Zgłoszenie nie poszło: ', 'The report did not go: ') . $why;
            }
        }
    } elseif ($action === 'upload') {
        $up = $_FILES['backup'] ?? null;
        @mkdir($INCOMING, 0700, true);
        $part = "$INCOMING/upload.part";
        if (!$up || $up['error'] !== UPLOAD_ERR_OK || !move_uploaded_file($up['tmp_name'], $part)) {
            $error = t('Plik nie dotarł w całości.', 'The file did not arrive whole.');
        } elseif (space_low_after(0)) {
            unlink($part);
            $error = t('Za mało miejsca w telefonie, żeby zostawić na nim kopię. Najpierw zwolnij trochę miejsca.',
                'The phone has too little space to keep the backup. Free some space first.');
        } elseif (!($info = backup_info($part))) {
            unlink($part);
            $error = t('To nie jest kopia SuplaDroid ani SuplaOS (bez hasła).', 'That is not a SuplaDroid or SuplaOS backup (without a password).');
        } elseif ($info['cloud'] !== '' && ($here = cloud_version()) !== ''
                && version_compare(ltrim($info['cloud'], 'v'), ltrim($here, 'v'), '>')) {
            unlink($part);
            $error = t("Ta kopia jest z nowszej wersji SUPLA Cloud ({$info['cloud']}) niż ta na telefonie ($here). Najpierw zaktualizuj SuplaDroid.",
                "This backup is from a newer SUPLA Cloud ({$info['cloud']}) than the one on this phone ($here). Update SuplaDroid first.");
        } else {
            rename($part, "$INCOMING/backup.tar.gz");
            $info += ['name' => basename($up['name'])];
            file_put_contents("$INCOMING/info.json", json_encode($info));
            $note = $IN_APP
                ? t('Kopia jest na telefonie. Przywróć ją w aplikacji SuplaDroid: na ekranie stanu jest ramka z przyciskiem „Przywróć”.',
                    'The backup is on the phone. Restore it in the SuplaDroid app: the status screen has a box with a "Restore" button.')
                : t("Kopia jest na telefonie. Przywrócisz ją w Termuksie: suplad restore $INCOMING/backup.tar.gz --force",
                    "The backup is on the phone. Restore it in Termux: suplad restore $INCOMING/backup.tar.gz --force");
        }
    } elseif ($action === 'discard') {
        @unlink("$INCOMING/backup.tar.gz");
        @unlink("$INCOMING/info.json");
        $note = t('Wgrana kopia usunięta.', 'The uploaded backup is deleted.');
    } elseif ($action === 'restart') {
        // Detached and a moment later: the restart stops this web server too.
        $bash = escapeshellarg("$PREFIX/bin/bash");
        $cmd = escapeshellarg("sleep 2; $bash " . escapeshellarg("$PREFIX/bin/suplad") . ' restart');
        proc_close(proc_open(["$PREFIX/bin/bash", '-c', "setsid nohup $bash -c $cmd </dev/null >/dev/null 2>&1 &"], [], $pipes));
        $note = t('Usługi uruchamiają się ponownie, to potrwa około minuty.', 'The services are restarting, this takes about a minute.');
    }
}

if ($signed && isset($_GET['state'])) {
    header('Content-Type: application/json');
    echo json_encode(state());
    exit;
}
$sets = $signed ? log_sets() : [];
$view = isset($sets[$_GET['view'] ?? '']) ? $_GET['view'] : 'supladroid';
if ($signed && isset($_GET['log'])) {
    $key = isset($sets[$_GET['log']]) ? $_GET['log'] : 'supladroid';
    $files = array_filter($sets[$key][1] ?? [], 'is_file');
    header('Content-Type: text/plain; charset=utf-8');
    header('Content-Disposition: attachment; filename="supladroid-' . $key . '.log"');
    foreach ($files as $f) {
        if (count($files) > 1) echo '== ', basename($f), "\n";
        echo hide_emails(tail_bytes($f, 4 * 1024 * 1024)), "\n";
    }
    exit;
}

$names = [
    'mariadb' => t('Baza danych (MariaDB)', 'Database (MariaDB)'),
    'php-fpm' => t('Programy Clouda (PHP)', 'Cloud programs (PHP)'),
    'nginx' => t('Serwer WWW (nginx)', 'Web server (nginx)'),
    'supla-server' => t('Serwer SUPLA', 'SUPLA server'),
    'supla-scheduler' => t('Harmonogramy', 'Schedules'),
    'supervisor' => t('Nadzór', 'Supervisor'),
    'phone-device' => t('Ten telefon jako urządzenie', 'This phone as a device'),
];
$csrf = h($_SESSION['csrf']);
$s = $signed ? state() : null;
?>
<!DOCTYPE html>
<html lang="<?= $pl ? 'pl' : 'en' ?>">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>SuplaDroid<?= !empty($s['phone']) ? ' · ' . h($s['phone']) : '' ?></title>
<style>
  body { margin: 0; background: #EFEBE3; color: #22211F; font: 16px/1.5 system-ui, sans-serif; }
  main { max-width: 640px; margin: 0 auto; padding: 24px; }
  header { display: flex; justify-content: space-between; align-items: baseline; }
  .label { font: 12px monospace; letter-spacing: .2em; text-transform: uppercase; color: #6E6A62; }
  h1 { font: bold 32px Georgia, serif; margin: 16px 0 24px; }
  .plate { background: #F8F6F1; border: 2px solid #22211F; border-radius: 3px; padding: 18px; margin: 16px 0; }
  .plate + .plate { margin-top: 24px; }
  .big { font: bold 34px monospace; margin: 4px 0 8px; }
  .mono { font-family: monospace; }
  .muted { color: #6E6A62; }
  .bad { color: #A8322A; }
  hr { border: 0; border-top: 1px solid #C9C3B6; margin: 14px 0; }
  .row { display: flex; align-items: center; gap: 14px; margin: 6px 0; }
  .lamp { width: 14px; height: 14px; border-radius: 2px; border: 2px solid #6E6A62; box-sizing: border-box; flex: none; }
  .lamp.on { background: #4C9A4E; border-color: #4C9A4E; }
  .lamp.failed { background: #F8F6F1; border-color: #C9701E; }
  button, input[type=file]::file-selector-button { font: bold 14px monospace; letter-spacing: .15em; text-transform: uppercase;
    background: #F8F6F1; color: #22211F; border: 2px solid #22211F; border-radius: 3px; padding: 12px 16px; cursor: pointer; }
  button.main { background: #22211F; color: #F8F6F1; width: 100%; }
  button.link { border: 0; background: none; padding: 4px 0; font-weight: normal; }
  input[type=email], input[type=password], input[type=text], textarea { width: 100%; box-sizing: border-box; font: 16px monospace; padding: 12px;
    border: 2px solid #22211F; border-radius: 3px; background: #F8F6F1; margin: 6px 0; }
  form { margin: 0; }
  .actions { display: flex; flex-wrap: wrap; gap: 10px; margin-top: 12px; }
  .logs a, .logs b { margin-right: 14px; white-space: nowrap; }
  pre { background: #F8F6F1; border: 1px solid #C9C3B6; padding: 12px; overflow: auto; max-height: 420px; font-size: 12px;
    white-space: pre-wrap; word-break: break-all; }
  a { color: inherit; }
</style>
</head>
<body>
<main>
<header>
  <span class="label">SuplaDroid<?= $s ? ' ' . h($s['version']) : '' ?><?= !empty($s['phone']) ? ' · ' . h($s['phone']) : '' ?></span>
  <?php if ($signed): ?>
  <form method="post"><input type="hidden" name="csrf" value="<?= $csrf ?>"><button class="link label" name="action" value="logout"><?= t('Wyloguj', 'Sign out') ?></button></form>
  <?php endif ?>
</header>
<?php if ($error): ?><p class="bad"><?= h($error) ?></p><?php endif ?>
<?php if ($note): ?><p><?= h($note) ?></p><?php endif ?>

<?php if (!$signed): ?>
<h1><?= t('Panel serwera', 'Server panel') ?></h1>
<p class="muted"><?= t('Zaloguj się kontem SUPLA Cloud z tego serwera.', 'Sign in with the SUPLA Cloud account of this server.') ?></p>
<form method="post">
  <input type="hidden" name="csrf" value="<?= $csrf ?>">
  <input type="email" name="email" placeholder="E-mail" required autofocus>
  <input type="password" name="password" placeholder="<?= t('Hasło', 'Password') ?>" required>
  <p><button class="main" name="action" value="login"><?= t('Zaloguj', 'Sign in') ?></button></p>
</form>
<p class="muted"><?= $IN_APP
  ? t('Nie pamiętasz hasła? Ustaw nowe w aplikacji SuplaDroid na telefonie: Więcej → Konto.',
      'Forgot the password? Set a new one in the SuplaDroid app on the phone: More → Account.')
  : t('Nie pamiętasz hasła? Ustaw nowe w Termuksie na telefonie: suplad password.',
      'Forgot the password? Set a new one in Termux on the phone: suplad password.') ?></p>
<?php else: ?>
<div class="plate">
  <div class="label"><?= t('Adres telefonu', 'Phone address') ?></div>
  <div class="big"><?= h($s['ip'] ?: '—') ?></div>
  <hr>
  <div class="label"><?= t('Cloud w przeglądarce', 'Cloud in the browser') ?></div>
  <div class="mono"><a href="http://<?= h($s['ip']) ?>:8080">http://<?= h($s['ip']) ?>:8080</a></div>
  <hr>
  <div class="label"><?= t('Konto', 'Account') ?></div>
  <div class="mono"><?= h($s['account']) ?></div>
</div>

<div class="label" style="margin-top:28px"><?= t('Usługi', 'Services') ?></div>
<div id="services">
<?php foreach ($s['services'] as $name => $on): ?>
  <div class="row"><span class="lamp <?= $on ? 'on' : 'failed' ?>" data-service="<?= h($name) ?>"></span><?= h($names[$name] ?? $name) ?></div>
<?php endforeach ?>
</div>
<?php if (!$IN_APP): ?>
<p><span class="label"><?= t('Bateria', 'Battery') ?></span> <span class="muted"><?= t('— tylko w aplikacji SuplaDroid, tak jak telefon jako urządzenie', '— only in the SuplaDroid app, like the phone as a device') ?></span></p>
<?php endif ?>
<?php if (isset($s['battery'])): ?>
<p><span class="label"><?= t('Bateria', 'Battery') ?></span> <span class="mono" id="battery"><?= (int)$s['battery']['level'] ?>%<?= $s['battery']['charging'] ? t(', ładuje się', ', charging') : t(', nie ładuje się', ', not charging') ?></span></p>
<?php endif ?>
<?php if (isset($s['space'])): ?>
<p><span class="label"><?= t('Miejsce', 'Storage') ?></span> <span class="mono<?= $s['space']['low'] ? ' bad' : '' ?>"><?= size_text($s['space']['free'] * 1048576) ?> <?= t('wolne', 'free') ?> · <?= t('baza', 'database') ?> <?= size_text($s['space']['db'] * 1048576) ?></span></p>
<?php if ($s['space']['low']): ?><p class="bad"><?= t('Kończy się miejsce w telefonie. Gdy zabraknie go zupełnie, baza danych przestanie zapisywać i serwer może stanąć. Zwolnij trochę miejsca.',
    'The phone is running out of space. When it is full, the database stops saving and the server may stop. Free some space.') ?></p><?php endif ?>
<?php endif ?>
<p><span class="label"><?= t('Pamięć', 'Memory') ?></span> <span class="mono" id="memory"><?= h($s['memory'] ?? '—') ?></span></p>
<p><span class="label"><?= t('Procesor', 'CPU') ?></span> <span class="mono" id="cpu"><?= h($s['cpu'] ?? '—') ?></span></p>
<?php if (!empty($s['backups']['count'])): ?>
<p class="muted"><?= t("Kopie zapasowe w Termuksie: {$s['backups']['count']}, razem " . size_text($s['backups']['bytes']) . '. Stare możesz usunąć.',
    "Backups in Termux: {$s['backups']['count']}, " . size_text($s['backups']['bytes']) . ' in all. Old ones can go.') ?></p>
<?php endif ?>
<form method="post" onsubmit="return confirm('<?= t('Uruchomić usługi ponownie? Przez około minutę serwer i ten panel nie będą odpowiadać.', 'Restart the services? For about a minute the server and this panel will not answer.') ?>')">
  <input type="hidden" name="csrf" value="<?= $csrf ?>">
  <button name="action" value="restart"><?= t('Uruchom usługi ponownie', 'Restart the services') ?></button>
</form>

<hr style="margin-top:28px">
<div class="label"><?= t('Kopia zapasowa', 'Backup') ?></div>
<p class="muted"><?= t('Baza, hasła i ustawienia w jednym pliku. Pobierz ją na komputer i trzymaj w bezpiecznym miejscu.',
    'The database, passwords and settings in one file. Download it to the computer and keep it safe.') ?></p>
<form method="post">
  <input type="hidden" name="csrf" value="<?= $csrf ?>">
  <button name="action" value="backup"><?= t('Pobierz kopię', 'Download a backup') ?></button>
</form>
<p class="muted"><?= t('Kopię z komputera (SuplaDroid albo SuplaOS bez hasła) możesz wgrać na telefon. Przywracasz ją potem w aplikacji na telefonie.',
    'A backup from the computer (SuplaDroid, or SuplaOS without a password) can go to the phone. You then restore it in the app on the phone.') ?></p>
<form method="post" enctype="multipart/form-data">
  <input type="hidden" name="csrf" value="<?= $csrf ?>">
  <input type="file" name="backup" accept=".gz,.tgz,application/gzip" required>
  <div class="actions"><button name="action" value="upload"><?= t('Wgraj na telefon', 'Upload to the phone') ?></button></div>
</form>
<?php if ($s['incoming']): $i = $s['incoming']; ?>
<div class="plate">
  <div class="label"><?= t('Wgrana kopia czeka na telefonie', 'An uploaded backup waits on the phone') ?></div>
  <p><?= h($i['name']) ?>: <?= $i['suplaos'] ? t('kopia SuplaOS', 'SuplaOS backup') : t('kopia SuplaDroid, konto ', 'SuplaDroid backup, account ') . h($i['account']) ?>,
    <?= t('z', 'from') ?> <?= h($i['created']) ?>. <?= $IN_APP ? t('Przywróć ją w aplikacji.', 'Restore it in the app.') : '' ?></p>
  <form method="post"><input type="hidden" name="csrf" value="<?= $csrf ?>"><button name="action" value="discard"><?= t('Usuń z telefonu', 'Delete from the phone') ?></button></form>
</div>
<?php endif ?>

<hr style="margin-top:28px">
<div class="label" id="logs"><?= t('Dzienniki', 'Logs') ?></div>
<p class="logs"><?php foreach ($sets as $key => [$label]): ?>
  <?= $key === $view ? '<b>' . h($label) . '</b>' : '<a href="/?view=' . h($key) . '#logs">' . h($label) . '</a>' ?>
<?php endforeach ?></p>
<pre id="log"><?= h(log_tail($sets[$view][1] ?? [], 200)) ?></pre>
<p><a href="/?log=<?= h($view) ?>"><?= t('Pobierz ten dziennik', 'Download this log') ?></a></p>
<form method="post"><input type="hidden" name="csrf" value="<?= $csrf ?>">
  <button name="action" value="logs"><?= t('Pobierz wszystkie dzienniki', 'Download all logs') ?></button></form>
<p class="muted"><?= t('Pobrane dzienniki są bez adresów e-mail, można je wrzucić na forum.',
    'Downloaded logs have the e-mail addresses cut out, so they can go to the forum.') ?></p>

<hr style="margin-top:28px">
<div class="label" id="issue"><?= t('Zgłoś problem', 'Report a problem') ?></div>
<?php if (!empty($issue)): ?>
<p><?= t('Wysłane. Kod zgłoszenia:', 'Sent. The report code:') ?> <b><?= h($issue) ?></b></p>
<p class="muted"><?= t('Wklej ten kod na forum SUPLA w wątku SuplaDroid, tam odpowiem.',
    'Post this code on the SUPLA forum in the SuplaDroid thread, I answer there.') ?></p>
<?php else: ?>
<form method="post" action="/#issue"><input type="hidden" name="csrf" value="<?= $csrf ?>">
  <textarea name="text" rows="4" maxlength="3000" placeholder="<?= t('Co nie działa? Od kiedy? Co już było sprawdzane?', 'What does not work? Since when, what have you tried?') ?>"><?= h($issue_text ?? '') ?></textarea>
  <input type="text" name="nick" maxlength="40" value="<?= h($issue_nick ?? '') ?>" placeholder="<?= t('Nick na forum (nieobowiązkowo)', 'Forum nick (optional)') ?>">
  <button name="action" value="issue"><?= t('Wyślij zgłoszenie', 'Send the report') ?></button></form>
<p class="muted"><?= t('Opis i wszystkie dzienniki (bez adresów e-mail) idą na serwer autora SuplaDroid i leżą tam 90 dni. Dostaniesz kod do wklejenia na forum.',
    'The description and all logs (without e-mail addresses) go to the SuplaDroid author\'s server and stay there for 90 days. You get a code to post on the forum.') ?></p>
<?php endif ?>

<script>
const log = document.getElementById('log');
log.scrollTop = log.scrollHeight;
// The lamps, the battery, memory and CPU follow the server without reloading the page (the log stays as it was).
setInterval(async () => {
  try {
    const s = await (await fetch('/?state=1')).json();
    for (const lamp of document.querySelectorAll('[data-service]')) {
      const on = s.services[lamp.dataset.service];
      lamp.className = 'lamp ' + (on ? 'on' : 'failed');
    }
    const b = document.getElementById('battery');
    document.getElementById('memory').textContent = s.memory || '—';
    document.getElementById('cpu').textContent = s.cpu || '—';
    if (b && s.battery) b.textContent = s.battery.level + '%' + (s.battery.charging ? <?= json_encode(t(', ładuje się', ', charging')) ?> : <?= json_encode(t(', nie ładuje się', ', not charging')) ?>);
  } catch (e) {
    for (const lamp of document.querySelectorAll('[data-service]')) lamp.className = 'lamp';
  }
}, 5000);
</script>
<?php endif ?>
</main>
</body>
</html>
