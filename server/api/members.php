<?php
header('Content-Type: application/json');
$cfg = require __DIR__ . '/../config.php';
$family = preg_replace('/[^A-Za-z0-9-]/', '', $_GET['family_code'] ?? '');
if ($family === '') { http_response_code(400); echo json_encode(['ok'=>false]); exit; }
$pdo = new PDO("mysql:host={$cfg['db_host']};dbname={$cfg['db_name']};charset=utf8mb4", $cfg['db_user'], $cfg['db_pass'], [PDO::ATTR_ERRMODE=>PDO::ERRMODE_EXCEPTION]);
$stmt = $pdo->prepare("SELECT name,lat,lng,battery,status,updated_at FROM members WHERE family_code=? ORDER BY updated_at DESC");
$stmt->execute([$family]);
echo json_encode(['ok'=>true,'members'=>$stmt->fetchAll(PDO::FETCH_ASSOC)]);
