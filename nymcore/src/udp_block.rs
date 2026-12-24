//! Stops this process from opening UDP sockets to the network.
//!
//! The browser sends pages through the mixnet with an HTTP proxy, but WebRTC ignores the
//! proxy and sends UDP straight from the phone, which shows a page the real IP address.
//! Removing WebRTC with a page script isn't enough: a page can take it back from a new
//! frame. So the kernel refuses the sockets themselves, for every thread, until the
//! process ends. Nothing in Dawny needs them: the Nym client talks to its gateway over TCP,
//! DNS inside the tunnel never touches a phone socket, and Android looks names up in
//! another process.

use libc::{c_long, c_uint, sock_filter, sock_fprog};

#[cfg(target_arch = "aarch64")]
const ARCH: u32 = 0xC000_00B7; // AUDIT_ARCH_AARCH64
#[cfg(target_arch = "x86_64")]
const ARCH: u32 = 0xC000_003E; // AUDIT_ARCH_X86_64

// Offsets in the kernel's `seccomp_data` (little-endian, so the low half comes first).
const NR: u32 = 0;
const ARCHITECTURE: u32 = 4;
const DOMAIN: u32 = 16;
const TYPE: u32 = 24;

const LOAD: u16 = 0x20; // BPF_LD | BPF_W | BPF_ABS
const AND: u16 = 0x54; // BPF_ALU | BPF_AND | BPF_K
const JUMP_EQ: u16 = 0x15; // BPF_JMP | BPF_JEQ | BPF_K
const RETURN: u16 = 0x06; // BPF_RET | BPF_K

const ALLOW: u32 = 0x7fff_0000;
const FAIL: u32 = 0x0005_0000;
const SET_MODE_FILTER: c_uint = 1;
/// Applies the filter to every thread, not only the calling one.
const ALL_THREADS: c_uint = 1;
/// The part of `type` that isn't SOCK_NONBLOCK or SOCK_CLOEXEC.
const TYPE_MASK: u32 = 0xf;

const fn op(code: u16, jt: u8, jf: u8, k: u32) -> sock_filter {
    sock_filter { code, jt, jf, k }
}

/// Installs the block and reports whether UDP sockets really are refused.
pub fn install() -> bool {
    if refused() {
        return true;
    }
    // "Address family not supported" is an answer Android's name lookups already expect
    // when they try a family the network doesn't have.
    let mut filter = [
        op(LOAD, 0, 0, ARCHITECTURE),
        op(JUMP_EQ, 0, 9, ARCH),
        op(LOAD, 0, 0, NR),
        op(JUMP_EQ, 0, 7, libc::SYS_socket as u32),
        op(LOAD, 0, 0, DOMAIN),
        op(JUMP_EQ, 1, 0, libc::AF_INET as u32),
        op(JUMP_EQ, 0, 4, libc::AF_INET6 as u32),
        op(LOAD, 0, 0, TYPE),
        op(AND, 0, 0, TYPE_MASK),
        op(JUMP_EQ, 0, 1, libc::SOCK_DGRAM as u32),
        op(RETURN, 0, 0, FAIL | libc::EAFNOSUPPORT as u32),
        op(RETURN, 0, 0, ALLOW),
    ];
    let program = sock_fprog { len: filter.len() as u16, filter: filter.as_mut_ptr() };
    // SAFETY: `program` and the filter it points to outlive both calls, which copy them.
    unsafe {
        if libc::prctl(libc::PR_SET_NO_NEW_PRIVS, 1 as c_long, 0 as c_long, 0 as c_long, 0 as c_long) != 0 {
            return false;
        }
        if libc::syscall(libc::SYS_seccomp, SET_MODE_FILTER, ALL_THREADS, &program as *const sock_fprog) != 0 {
            return false;
        }
    }
    refused()
}

/// Tries to open one IPv4 and one IPv6 UDP socket. Nothing is sent either way.
pub fn refused() -> bool {
    [libc::AF_INET, libc::AF_INET6].iter().all(|&family| {
        // SAFETY: plain socket calls; a socket that does open is closed again.
        unsafe {
            let fd = libc::socket(family, libc::SOCK_DGRAM | libc::SOCK_CLOEXEC, 0);
            if fd >= 0 {
                libc::close(fd);
            }
            fd < 0
        }
    })
}
