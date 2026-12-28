// No external ICE server, remote endpoint or signaling service. Counters only.
export function counters(stats) {
    let audioPackets = 0, videoFrames = 0;
    stats.forEach(sample => {
        if (sample.type !== 'inbound-rtp') return;
        const kind = sample.kind || sample.mediaType;
        if (kind === 'audio') audioPackets += sample.packetsReceived || 0;
        if (kind === 'video') videoFrames += sample.framesDecoded || 0;
    });
    return { audioPackets, videoFrames };
}
export async function loopback(signal, host = globalThis) {
    if (!host.isSecureContext || !host.navigator.mediaDevices?.getUserMedia || !host.RTCPeerConnection) {
        return { status:'fail', reason:'unavailable' };
    }
    let stream, sender, receiver, timeout, interval, active = true;
    const stop = source => source?.getTracks().forEach(track => track.stop());
    let reason = 'media';
    let interrupt;
    const cancelled = new Promise((resolve, reject) => {
        interrupt = () => { reason = 'cancelled'; reject(Error('cancelled')); };
        signal.addEventListener('abort', interrupt, {once:true});
        timeout = setTimeout(() => { reason = 'timeout'; reject(Error('timeout')); }, 20000);
    });
    const check = async () => {
        const captured = await host.navigator.mediaDevices.getUserMedia({ audio:true,
            video:{width:{ideal:320},height:{ideal:240},frameRate:{ideal:15}} });
        if (!active || signal.aborted) { stop(captured); throw Error('cancelled'); }
        stream = captured;
        sender = new host.RTCPeerConnection({iceServers:[]});
        receiver = new host.RTCPeerConnection({iceServers:[]});
        stream.getTracks().forEach(track => sender.addTrack(track, stream));
        // Browser-native candidates stay in memory on this phone only.
        const connect = (from, to) => {
            const queued = [];
            from.onicecandidate = event => {
                if (!active || !event.candidate) return;
                if (!to.remoteDescription) queued.push(event.candidate);
                else to.addIceCandidate(event.candidate).catch(() => {});
            };
            return async () => {
                await from.setLocalDescription();
                await to.setRemoteDescription(from.localDescription);
                for (const candidate of queued) await to.addIceCandidate(candidate);
            };
        };
        const offer = connect(sender, receiver);
        const answer = connect(receiver, sender);
        await offer();
        await answer();
        if (!active || signal.aborted) throw Error('cancelled');
        return new Promise((resolve,reject) => {
            interval = setInterval(async () => {
                try {
                    const values = counters(await receiver.getStats());
                    if (values.audioPackets > 2 && values.videoFrames > 2) resolve(values);
                } catch { reject(Error('media')); }
            }, 350);
        });
    };
    let measured;
    try {
        if (signal.aborted) return {status:'fail',reason:'cancelled'};
        measured = await Promise.race([check(), cancelled]);
    } catch (error) {
        if (error?.name === 'NotAllowedError') reason = 'permission';
        return {status:'fail', reason};
    } finally {
        active = false;
        clearTimeout(timeout);
        clearInterval(interval);
        signal.removeEventListener('abort', interrupt);
        stop(stream);
        sender?.close();
        receiver?.close();
    }
    const released = stream.getTracks().every(track => track.readyState === 'ended');
    return released ? { status:'pass', ...measured, released } : { status:'fail', reason:'media' };
}
