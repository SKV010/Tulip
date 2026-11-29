use serde::{Deserialize, Serialize};
use std::collections::HashSet;
use std::net::Ipv4Addr;
use std::os::windows::process::CommandExt;
use std::process::Command;

const CREATE_NO_WINDOW: u32 = 0x08000000;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct NetworkInfo {
    pub local_ips: Vec<String>,
    pub udp_targets: Vec<String>,
    pub interfaces: Vec<InterfaceEntry>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct InterfaceEntry {
    pub name: String,
    pub ip: String,
    pub kind: String, // "Hotspot/Tether", "Wi-Fi", "Ethernet", "Other"
}

pub fn get_network_info() -> NetworkInfo {
    let mut local_ips = Vec::new();
    let mut broadcasts: HashSet<String> = HashSet::from(["255.255.255.255".to_string()]);
    let mut gateways: HashSet<String> = HashSet::new();
    let mut interfaces = Vec::new();

    if let Ok(output) = Command::new("ipconfig")
        .creation_flags(CREATE_NO_WINDOW)
        .output()
    {
        let text = String::from_utf8_lossy(&output.stdout);
        let mut current_adapter = String::from("Adapter");
        let mut current_ip: Option<String> = None;

        for line in text.lines() {
            let trimmed = line.trim();
            if !line.starts_with(' ') && !line.starts_with('\t') && trimmed.ends_with(':') {
                current_adapter = trimmed.trim_end_matches(':').to_string();
                current_ip = None;
                continue;
            }

            if let Some(val) = extract_ipconfig_value(trimmed, "IPv4 Address") {
                if let Some(ip) = extract_ipv4(&val) {
                    if !ip.starts_with("127.") && !ip.starts_with("169.254.") {
                        if !local_ips.contains(&ip) {
                            local_ips.push(ip.clone());
                        }
                        let kind = classify_adapter(&current_adapter, &ip);
                        interfaces.push(InterfaceEntry {
                            name: current_adapter.clone(),
                            ip: ip.clone(),
                            kind,
                        });
                    }
                    current_ip = Some(ip);
                }
                continue;
            }

            if let Some(val) = extract_ipconfig_value(trimmed, "Subnet Mask") {
                if let (Some(ref ip_str), Some(mask_str)) = (&current_ip, extract_ipv4(&val)) {
                    if let (Ok(ip), Ok(mask)) = (ip_str.parse::<Ipv4Addr>(), mask_str.parse::<Ipv4Addr>()) {
                        let ip_u = u32::from(ip);
                        let mask_u = u32::from(mask);
                        let bcast = Ipv4Addr::from(ip_u | !mask_u);
                        broadcasts.insert(bcast.to_string());
                    }
                }
                continue;
            }

            if let Some(val) = extract_ipconfig_value(trimmed, "Default Gateway") {
                if let Some(gw) = extract_ipv4(&val) {
                    if gw != "0.0.0.0" {
                        gateways.insert(gw);
                    }
                }
            }
        }
    }

    if let Ok(output) = Command::new("route")
        .args(["print", "-4"])
        .creation_flags(CREATE_NO_WINDOW)
        .output()
    {
        let text = String::from_utf8_lossy(&output.stdout);
        for line in text.lines() {
            let parts: Vec<&str> = line.split_whitespace().collect();
            if parts.len() >= 4 && parts[0] == "0.0.0.0" && parts[1] == "0.0.0.0" {
                let gw = parts[2];
                if gw.parse::<Ipv4Addr>().is_ok() && gw != "0.0.0.0" {
                    gateways.insert(gw.to_string());
                }
            }
        }
    }

    let mut targets: Vec<String> = broadcasts.union(&gateways).cloned().collect();
    targets.sort();

    NetworkInfo {
        local_ips,
        udp_targets: targets,
        interfaces,
    }
}

fn extract_ipconfig_value(line: &str, key: &str) -> Option<String> {
    if line.starts_with(key) {
        if let Some(idx) = line.find(':') {
            return Some(line[idx + 1..].trim().to_string());
        }
    }
    None
}

fn extract_ipv4(s: &str) -> Option<String> {
    // Strip trailing "(Preferred)" etc.
    let token = s.split(|c: char| !c.is_ascii_digit() && c != '.')
        .find(|part| part.parse::<Ipv4Addr>().is_ok())?;
    Some(token.to_string())
}

fn classify_adapter(name: &str, ip: &str) -> String {
    let lower = name.to_lowercase();
    if ip.starts_with("192.168.137.")
        || lower.contains("rndis")
        || lower.contains("usb")
        || lower.contains("tether")
        || lower.contains("mobile")
        || lower.contains("wi-fi direct")
    {
        "Hotspot/Tether".to_string()
    } else if lower.contains("wi-fi") || lower.contains("wireless") || lower.contains("wlan") {
        "Wi-Fi".to_string()
    } else if lower.contains("ethernet") {
        "Ethernet".to_string()
    } else {
        "Other".to_string()
    }
}

pub fn check_firewall_rules() -> bool {
    let http_ok = Command::new("netsh")
        .args(["advfirewall", "firewall", "show", "rule", "name=Tulip Studio HTTP 8765"])
        .creation_flags(CREATE_NO_WINDOW)
        .output()
        .map(|o| o.status.success())
        .unwrap_or(false);
    let udp_ok = Command::new("netsh")
        .args(["advfirewall", "firewall", "show", "rule", "name=Tulip Studio UDP 8766"])
        .creation_flags(CREATE_NO_WINDOW)
        .output()
        .map(|o| o.status.success())
        .unwrap_or(false);
    http_ok && udp_ok
}

pub fn add_firewall_rules_elevated() -> Result<(), String> {
    let ps_cmd = concat!(
        "netsh advfirewall firewall delete rule name='Tulip Studio HTTP 8765' > $null 2>&1; ",
        "netsh advfirewall firewall delete rule name='Tulip Studio UDP 8766' > $null 2>&1; ",
        "netsh advfirewall firewall add rule name='Tulip Studio HTTP 8765' dir=in action=allow protocol=TCP localport=8765 profile=any; ",
        "netsh advfirewall firewall add rule name='Tulip Studio UDP 8766' dir=in action=allow protocol=UDP localport=8766 profile=any"
    );
    let status = Command::new("powershell")
        .args([
            "-NoProfile",
            "-Command",
            &format!(
                "Start-Process powershell -Verb RunAs -Wait -ArgumentList '-NoProfile -Command \"{}\"'",
                ps_cmd
            ),
        ])
        .creation_flags(CREATE_NO_WINDOW)
        .status()
        .map_err(|e| format!("Failed to launch elevated firewall command: {}", e))?;

    if status.success() {
        Ok(())
    } else {
        Err("Firewall elevation cancelled or failed".to_string())
    }
}
