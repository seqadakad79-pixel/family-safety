<?php
// Consensual live screen relay: sharer uploads throttled JPEG frames,
// viewer polls for the latest frame. Only the newest frame is kept.
header('Content-Type: application/json');
$cfg = require __DIR__ . '/../config.php';
$pdo = new PDO("mysql:host={$cfg['db_host']};dbname={$cfg['db_name']};charset=utf8mb4", $cfg['db_user'], $cfg['db_pass'], [PDO::ATTR_ERRMODE=>PDO::ERRMODE_EXCEPTION]);
$pdo->exec("CREATE TABLE IF NOT EXISTS live_frames (
 family_code VARCHAR(32) NOT NULL, device_id VARCHAR(64) NOT NULL,
 name VARCHAR(80) NOT NULL DEFAULT 'Family member',
 seq BIGINT NOT NULL DEFAULT 0, active TINYINT NOT NULL DEFAULT 0,
 image MEDIUMTEXT NULL,
 updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
 PRIMARY KEY (family_code, device_id))");

if ($_SERVER['REQUEST_METHOD'] === 'POST') {
    $in = json_decode(file_get_contents('php://input'), true) ?: $_POST;
    $family = preg_replace('/[^A-Za-z0-9-]/', '', $in['family_code'] ?? '');
    $device = preg_replace('/[^A-Za-z0-9-]/', '', $in['device_id'] ?? '');
    $name = substr(trim($in['name'] ?? 'Family member'), 0, 80);
    if ($family === '' || $device === '') { http_response_code(400); echo json_encode(['ok'=>false,'error'=>'family_code and device_id required']); exit; }
    if (($in['action'] ?? '') === 'stop') {
        $stmt = $pdo->prepare("INSERT INTO live_frames (family_code,device_id,name,seq,active,image) VALUES (?,?,?,0,0,NULL)
            ON DUPLICATE KEY UPDATE active=0, image=NULL, name=VALUES(name)");
        $stmt->execute([$family,$device,$name]);
        echo json_encode(['ok'=>true,'stopped'=>true]); exit;
    }
    $image = $in['image_base64'] ?? '';
    if (!is_string($image) || $image === '' || strlen($image) > 400000) { http_response_code(400); echo json_encode(['ok'=>false,'error'=>'image_base64 required (max ~300KB jpeg)']); exit; }
    $seq = (int)($in['seq'] ?? 0);
    $stmt = $pdo->prepare("INSERT INTO live_frames (family_code,device_id,name,seq,active,image) VALUES (?,?,?,?,1,?)
        ON DUPLICATE KEY UPDATE name=VALUES(name), seq=VALUES(seq), active=1, image=VALUES(image)");
    $stmt->execute([$family,$device,$name,$seq,$image]);
    echo json_encode(['ok'=>true,'seq'=>$seq]); exit;
}

// GET: latest active frame from another family member.
$family = preg_replace('/[^A-Za-z0-9-]/', '', $_GET['family_code'] ?? '');
$exclude = preg_replace('/[^A-Za-z0-9-]/', '', $_GET['exclude_device'] ?? '');
if ($family === '') { http_response_code(400); echo json_encode(['ok'=>false]); exit; }
$stmt = $pdo->prepare("SELECT device_id,name,seq,active,image,UNIX_TIMESTAMP(updated_at) AS ts, UNIX_TIMESTAMP() AS now_ts
    FROM live_frames WHERE family_code=? AND device_id<>? AND active=1 ORDER BY updated_at DESC LIMIT 1");
$stmt->execute([$family,$exclude]);
$row = $stmt->fetch(PDO::FETCH_ASSOC);
if (!$row) { echo json_encode(['ok'=>true,'active'=>false]); exit; }
$age = max(0, (int)$row['now_ts'] - (int)$row['ts']);
if ($age > 10) { echo json_encode(['ok'=>true,'active'=>false,'name'=>$row['name'],'age_sec'=>$age]); exit; }
echo json_encode(['ok'=>true,'active'=>true,'device_id'=>$row['device_id'],'name'=>$row['name'],
    'seq'=>(int)$row['seq'],'age_sec'=>$age,'image_base64'=>$row['image']]);
