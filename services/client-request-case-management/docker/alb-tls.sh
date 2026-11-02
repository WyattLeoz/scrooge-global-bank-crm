#!/bin/sh
# Starts the service, first giving it a certificate for the internal load balancer's HTTPS port.
#
# When CRM_ALB_TLS_PORT is set, a new EC P-256 key and self-signed certificate are made in
# /tmp/alb-tls (mode 0700), in a PKCS12 keystore with a random password, and the keystore's path
# and password are passed to the application (AlbTlsConnectorConfig) as CRM_ALB_TLS_KEYSTORE and
# CRM_ALB_TLS_KEYSTORE_PASSWORD. The load balancer does not check target certificates, so a key
# made at each start is enough; no key is ever in the image. When the variable is unset (local
# runs, one-off tasks) nothing is made. Either way the arguments run as the container's command.
set -eu

if [ -n "${CRM_ALB_TLS_PORT:-}" ]; then
  dir=/tmp/alb-tls
  umask 077
  rm -rf "$dir"
  mkdir -m 0700 "$dir"
  CRM_ALB_TLS_KEYSTORE="$dir/alb.p12"
  CRM_ALB_TLS_KEYSTORE_PASSWORD="$(head -c 32 /dev/urandom | base64 | tr -d '\n')"
  export CRM_ALB_TLS_KEYSTORE CRM_ALB_TLS_KEYSTORE_PASSWORD
  # The password is read from the environment, so it never appears in a process listing.
  keytool -genkeypair -noprompt -alias alb -keyalg EC -groupname secp256r1 -sigalg SHA256withECDSA \
    -validity 825 -dname "CN=client-request-case-management.alb-target" -storetype PKCS12 -keystore "$CRM_ALB_TLS_KEYSTORE" \
    -storepass:env CRM_ALB_TLS_KEYSTORE_PASSWORD -keypass:env CRM_ALB_TLS_KEYSTORE_PASSWORD
fi

exec "$@"
