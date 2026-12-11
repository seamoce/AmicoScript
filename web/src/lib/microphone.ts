/** Permission prompts aren't abortable. Release a late grant instead of starting a hidden recording. */
export async function acquireMicrophone(signal: AbortSignal): Promise<MediaStream | null> {
  const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
  if (!signal.aborted) return stream;
  for (const track of stream.getTracks()) track.stop();
  return null;
}
