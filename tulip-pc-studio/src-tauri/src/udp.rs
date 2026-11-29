use crate::network;
use crate::server::HTTP_PORT;
use std::net::UdpSocket;
use std::sync::Arc;
use std::time::{Duration, Instant};
use tokio::sync::watch;

pub const UDP_PORT: u16 = 8766;

pub fn run_udp_discovery(
    shutdown_rx: watch::Receiver<bool>,
    log_fn: Arc<dyn Fn(&str) + Send + Sync>,
) {
    let sock = match UdpSocket::bind(format!("0.0.0.0:{}", UDP_PORT)) {
        Ok(s) => s,
        Err(e) => {
            log_fn(&format!("[UDP] Failed to bind 0.0.0.0:{}: {}", UDP_PORT, e));
            return;
        }
    };
    let _ = sock.set_broadcast(true);
    let _ = sock.set_read_timeout(Some(Duration::from_millis(400)));

    let ack_payload = format!("TULIP_STUDIO_ACK|{}", HTTP_PORT);
    let beacon_payload = format!("TULIP_STUDIO_BEACON|{}", HTTP_PORT);
    let mut cached_targets = vec!["255.255.255.255".to_string()];
    let mut last_target_refresh = Instant::now() - Duration::from_secs(20);
    let mut last_beacon = Instant::now() - Duration::from_secs(10);

    log_fn(&format!("[UDP] Discovery listening on 0.0.0.0:{}", UDP_PORT));

    let mut buf = [0u8; 1024];
    while !*shutdown_rx.borrow() {
        if last_target_refresh.elapsed() > Duration::from_secs(10) {
            cached_targets = network::get_network_info().udp_targets;
            last_target_refresh = Instant::now();
        }

        if last_beacon.elapsed() >= Duration::from_millis(2500) {
            for target in &cached_targets {
                let _ = sock.send_to(beacon_payload.as_bytes(), format!("{}:{}", target, UDP_PORT));
            }
            last_beacon = Instant::now();
        }

        match sock.recv_from(&mut buf) {
            Ok((len, addr)) => {
                let msg = String::from_utf8_lossy(&buf[..len]).trim().to_string();
                if msg == "TULIP_STUDIO_DISCOVER" {
                    let _ = sock.send_to(ack_payload.as_bytes(), addr);
                    log_fn(&format!("[UDP] Replied ACK to {}", addr));
                }
            }
            Err(ref e)
                if e.kind() == std::io::ErrorKind::WouldBlock
                    || e.kind() == std::io::ErrorKind::TimedOut => {}
            Err(e) => {
                log_fn(&format!("[UDP] Socket warning: {}", e));
                std::thread::sleep(Duration::from_millis(300));
            }
        }
        let _ = shutdown_rx.has_changed();
    }

    log_fn("[UDP] Discovery stopped");
}
