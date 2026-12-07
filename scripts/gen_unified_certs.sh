#!/usr/bin/env bash
set -euo pipefail

# ==============================================================================
# VelaWatchNav 统一签名生成脚本
# 生成同源 RSA-2048 密钥：
#   1. android-companion/app/keystore/velanav.jks (Android Debug & Release 签名)
#   2. android-companion/keystore.properties      (Gradle 自动读取)
#   3. watch-quickapp/sign/debug/{certificate.pem,private.pem}
#   4. watch-quickapp/sign/release/{certificate.pem,private.pem}
# 并打印高德开放平台所需的 SHA1 指纹（包名：com.jichi.velanav）
# ==============================================================================

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
KEYSTORE_DIR="$ROOT_DIR/android-companion/app/keystore"
JKS_PATH="$KEYSTORE_DIR/velanav.jks"
P12_PATH="$KEYSTORE_DIR/velanav.p12"
PROPS_PATH="$ROOT_DIR/android-companion/keystore.properties"

WATCH_DEBUG_SIGN="$ROOT_DIR/watch-quickapp/sign/debug"
WATCH_RELEASE_SIGN="$ROOT_DIR/watch-quickapp/sign/release"

ALIAS="velanav"
STORE_PASS="${VELANAV_STORE_PASS:-velanav123456}"
KEY_PASS="${VELANAV_KEY_PASS:-velanav123456}"
DNAME="CN=VelaNav, OU=Dev, O=Personal, L=BJ, ST=BJ, C=CN"

command -v keytool >/dev/null 2>&1 || { echo "ERROR: keytool not found (install JDK 17+)."; exit 1; }
command -v openssl >/dev/null 2>&1 || { echo "ERROR: openssl not found."; exit 1; }

mkdir -p "$KEYSTORE_DIR" "$WATCH_DEBUG_SIGN" "$WATCH_RELEASE_SIGN"

if [[ -f "$JKS_PATH" ]]; then
  echo "[!] 检测到已有 $JKS_PATH，跳过重新生成（如需重置请先手动删除该文件）。"
else
  echo "[1/4] 生成标准 Android 密钥库 ($JKS_PATH)..."
  keytool -genkeypair \
    -alias "$ALIAS" \
    -keyalg RSA \
    -keysize 2048 \
    -validity 36500 \
    -keystore "$JKS_PATH" \
    -storetype JKS \
    -storepass "$STORE_PASS" \
    -keypass "$KEY_PASS" \
    -dname "$DNAME"
fi

echo "[2/4] 写入 Android Gradle 签名配置 ($PROPS_PATH)..."
cat > "$PROPS_PATH" <<EOF
storeFile=keystore/velanav.jks
storePassword=$STORE_PASS
keyAlias=$ALIAS
keyPassword=$KEY_PASS
EOF

echo "[3/4] 导出 PKCS12 并转换为 Vela 快应用 certificate.pem / private.pem..."
rm -f "$P12_PATH"
keytool -importkeystore \
  -srckeystore "$JKS_PATH" \
  -srcstoretype JKS \
  -srcstorepass "$STORE_PASS" \
  -srcalias "$ALIAS" \
  -srckeypass "$KEY_PASS" \
  -destkeystore "$P12_PATH" \
  -deststoretype PKCS12 \
  -deststorepass "$STORE_PASS" \
  -destkeypass "$KEY_PASS" \
  -noprompt

openssl pkcs12 -in "$P12_PATH" -passin "pass:$STORE_PASS" -nokeys -clcerts -out "$WATCH_DEBUG_SIGN/certificate.pem"
openssl pkcs12 -in "$P12_PATH" -passin "pass:$STORE_PASS" -nocerts -nodes -out "$WATCH_DEBUG_SIGN/private.pem"

cp "$WATCH_DEBUG_SIGN/certificate.pem" "$WATCH_RELEASE_SIGN/certificate.pem"
cp "$WATCH_DEBUG_SIGN/private.pem" "$WATCH_RELEASE_SIGN/private.pem"
rm -f "$P12_PATH"

echo "[4/4] 提取高德开放平台注册所需 SHA1 指纹："
echo "=================================================================="
echo "  包名 (PackageName): com.jichi.velanav"
keytool -list -v -keystore "$JKS_PATH" -storepass "$STORE_PASS" -alias "$ALIAS" | grep -E "SHA1:|SHA256:"
echo "=================================================================="
echo "完成！请将上述 SHA1 填写到高德开放平台 Android Key（调试版与发布版均使用同一 JKS）。"
echo "注意：若此前手机或手表已安装过其他签名版本，请先彻底卸载双端旧应用再重装。"
