# The web container emits just a fixed marker and status code per HTTPS response.
# Drop everything else, including entrypoint diagnostics, without echoing any line.
$0 ~ /^APHRODITE_HTTP [1-5][0-9][0-9]$/ {
    requests++
    if ($2 >= 500) errors++
}
END {
    printf "responses=%d errors_5xx=%d\n", requests, errors
    # Short outages matter for a low-volume beta. A working login should log at least once.
    if (!requests || (errors >= 3 && errors * 100 > requests * 2)) exit 1
}
