<?php
header('Content-Type: application/json');
$cfg = require __DIR__ . '/../config.php';
$in = json_decode(file_get_contents('php://input'), true) ?: $_POST;
$family = preg_replace('/[^A-Za-z0-9-]/', '', $in['family_code'] ?? '');
$device = preg_replace('/[^A-Za-z0-9-]/', '', $in['device_id'] ?? '');
$name = substr(trim($in['name'] ?? 'Family member'), 0, 80);
if ($family === '' || $device === '') { http_response_code(400); echo json_encode(['ok'=>false,'error'=>'family_code and device_id required']); exit; }
$pdo = new PDO("mysql:host={$cfg['db_host']};dbname={$cfg['db_name']};charset=utf8mb4", $cfg['db_user'], $cfg['db_pass'], [PDO::ATTR_ERRMODE=>PDO::ERRMODE_EXCEPTION]);
$stmt = $pdo->prepare("INSERT INTO members (family_code,device_id,name,lat,lng,battery,status) VALUES (?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE name=VALUES(name),lat=VALUES(lat),lng=VALUES(lng),battery=VALUES(battery),status=VALUES(status)");
$stmt->execute([$family,$device,$name,isset($in['lat'])?(float)$in['lat']:null,isset($in['lng'])?(float)$in['lng']:null,isset($in['battery'])?(int)$in['battery']:null,substr($in['status']??'ok',0,32)]);
echo json_encode(['ok'=>true]);
