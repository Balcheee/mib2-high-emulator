package emu.arm;

/** A piece of ARM code that was translated to Java: does its work on the processor and says where it goes on. */
public interface Code { int go(Arm a, int pc) throws Exception; }
