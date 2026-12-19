// Synthetic TVs used by the staging smoke. A transport reset can take the
// paired TV with the phone. While that TV is absent PHONE_RESUME must be busy.
export async function rebindScreens(screens, attach) {
  const resumed = await Promise.all(screens.map(async tv => {
    if (!tv.closed) return tv;
    if (tv.CLOSED) throw Error("terminal TV close");
    const next = await attach(await tv.recover());
    if (next.WELCOME.member !== tv.WELCOME.member || next.TITLE.g !== tv.TITLE.g)
      throw Error("changed TV seat or title");
    await next.status("fileReady");
    return next;
  }));
  // This smoke uses two already verified fixture copies. Both simulators
  // land on the rebind anchor, including a peer whose socket survived.
  const holds = await Promise.all(resumed.map(tv => tv.expect("STATE", s => s.mode === "hold")));
  if (holds.some(s => s.rev !== holds[0].rev || s.media !== holds[0].media)) throw Error("split rebind");
  await Promise.all(resumed.map(tv => tv.status("buffered")));
  await Promise.all(resumed.map(tv => tv.expect("STATE", s => s.mode === "running" && s.rev > holds[0].rev)));
  return resumed;
}
