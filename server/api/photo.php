<?php
// Shared photo sync: owner uploads photos they picked / auto-shared (opt-in),
// family members with the same family code can download them. Owner can delete.
header('Content-Type: application/json');
$cfg = require __DIR__ . '/../config.php';
$pdo = new PDO("mysql:host={$cfg['db_host']};dbname={$cfg['db_name']};charset=utf8mb4", $cfg['db_user'], $cfg['db_pass'], [PDO::ATTR_ERRMODE=>PDO::ERRMODE_EXCEPTION]);
$pdo->exec("CREATE TABLE IF NOT EXISTS shared_photos (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 family_code VARCHAR(32) NOT NULL, device_id VARCHAR(64) NOT NULL,
 name VARCHAR(80) NOT NULL DEFAULT 'Family member',
 photo_id VARCHAR(64) NOT NULL, image MEDIUMTEXT NOT NULL,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 UNIQUE KEY uniq_photo (family_code, device_id, photo_id))");

if ($_SERVER['REQUEST_METHOD'] === 'POST') {
    $in = json_decode(file_get_contents('php://input'), true) ?: $_POST;
    $family = preg_replace('/[^A-Za-z0-9-]/', '', $in['family_code'] ?? '');
    $device = preg_replace('/[^A-Za-z0-9-]/', '', $in['device_id'] ?? '');
    $name = substr(trim($in['name'] ?? 'Family member'), 0, 80);
    $photoId = preg_replace('/[^A-Za-z0-9-]/', '', $in['photo_id'] ?? '');
    if ($family === '' || $device === '' || $photoId === '') { http_response_code(400); echo json_encode(['ok'=>false,'error'=>'family_code, device_id, photo_id required']); exit; }
    if (($in['action'] ?? '') === 'delete') {
        $stmt = $pdo->prepare("DELETE FROM shared_photos WHERE family_code=? AND device_id=? AND photo_id=?");
        $stmt->execute([$family,$device,$photoId]);
        echo json_encode(['ok'=>true,'deleted'=>$stmt->rowCount()]); exit;
    }
    $image = $in['image_base64'] ?? '';
    if (!is_string($image) || $image === '' || strlen($image) > 2000000) { http_response_code(400); echo json_encode(['ok'=>false,'error'=>'image_base64 required (max ~1.5MB jpeg)']); exit; }
    $stmt = $pdo->prepare("INSERT INTO shared_photos (family_code,device_id,name,photo_id,image) VALUES (?,?,?,?,?)
        ON DUPLICATE KEY UPDATE name=VALUES(name), image=VALUES(image)");
    $stmt->execute([$family,$device,$name,$photoId,$image]);
    echo json_encode(['ok'=>true,'photo_id'=>$photoId]); exit;
}

// GET list (metadata only) or single photo with ?id=
$family = preg_replace('/[^A-Za-z0-9-]/', '', $_GET['family_code'] ?? '');
if ($family === '') { http_response_code(400); echo json_encode(['ok'=>false]); exit; }
if (isset($_GET['id'])) {
    $stmt = $pdo->prepare("SELECT id,device_id,name,photo_id,image,created_at FROM shared_photos WHERE family_code=? AND id=?");
    $stmt->execute([$family,(int)$_GET['id']]);
    $row = $stmt->fetch(PDO::FETCH_ASSOC);
    if (!$row) { http_response_code(404); echo json_encode(['ok'=>false]); exit; }
    echo json_encode(['ok'=>true,'photo'=>$row]); exit;
}
$stmt = $pdo->prepare("SELECT id,device_id,name,photo_id,created_at FROM shared_photos WHERE family_code=? ORDER BY id DESC LIMIT 60");
$stmt->execute([$family]);
echo json_encode(['ok'=>true,'photos'=>$stmt->fetchAll(PDO::FETCH_ASSOC)]);
