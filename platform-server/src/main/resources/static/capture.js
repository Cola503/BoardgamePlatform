// Downsample the input device's native rate into 80 ms, 16 kHz mono packets.
// The processor never sends microphone sound to the device's speakers.
class AvalonCapture extends AudioWorkletProcessor {
  phase=0;
  count=0;
  sum=0;
  offset=0;
  samples=new Int16Array(1280);
  process(inputs){
    const channel=inputs[0]?.[0];
    if(!channel)return true;
    for(const value of channel){
      this.sum+=value;
      this.count++;
      this.phase+=16000;
      if(this.phase<sampleRate)continue;
      this.phase-=sampleRate;
      this.samples[this.offset++]=Math.round(32767*Math.max(-1,Math.min(1,this.sum/this.count)));
      this.count=this.sum=0;
      if(this.offset===1280){
        const buffer=this.samples.buffer;
        this.port.postMessage(buffer,[buffer]);
        this.samples=new Int16Array(1280);this.offset=0;
      }
    }
    return true;
  }
}
registerProcessor('avalon-capture',AvalonCapture);
