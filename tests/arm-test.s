.syntax unified
.arch armv7-a
.fpu vfpv3
.arm
.text
.global whole, memory, calls, points, doubles, table
@ whole numbers: every kind of arithmetic, shift and condition; r0, r1 -> r0
whole:
 push {r4-r9, lr}
 mov r4, #0
 adds r5, r0, r1
 adc r4, r4, r5
 adcs r5, r4, r0, lsl #3
 rsc r6, r5, r1
 subs r7, r0, r1
 sbc r8, r7, r6
 sbcs r8, r8, r1, ror #7
 addcs r4, r4, #1
 addmi r4, r4, #2
 addvs r4, r4, #4
 addne r4, r4, #8
 cmp r0, r1
 addhi r4, r4, #16
 addls r4, r4, #32
 addge r4, r4, #64
 addlt r4, r4, #128
 addgt r4, r4, #256
 addle r4, r4, #512
 eor r4, r4, r5
 movs r9, r0, lsr #32
 addcs r4, r4, #1024
 movs r9, r0, asr #32
 eor r4, r4, r9
 movs r9, r1, rrx
 eorcs r4, r4, r9
 and r9, r1, #255
 add r4, r4, r0, lsl r9
 add r4, r4, r0, lsr r9
 eor r4, r4, r0, asr r9
 eor r4, r4, r0, ror r9
 orr r4, r4, r1, lsr #5
 bic r4, r4, r0, lsl #9
 mvn r9, r1, asr #3
 eor r4, r4, r9
 tst r0, r1
 rsbeq r4, r4, #7
 teq r0, r1, lsl #1
 rsbmi r4, r4, r1
 cmn r0, r1
 rsbcs r4, r4, #3
 mul r5, r0, r1
 mla r5, r5, r0, r1
 mls r5, r5, r1, r0
 umull r6, r7, r0, r1
 smull r8, r9, r0, r1
 eor r4, r4, r5
 add r4, r4, r6
 eor r4, r4, r7
 add r4, r4, r8
 eor r4, r4, r9
 umlal r6, r7, r1, r5
 eor r4, r4, r7
 smlalbt r6, r7, r0, r1
 add r4, r4, r6
 smmlar r5, r0, r1, r7
 eor r4, r4, r5
 ubfx r5, r0, #5, #11
 sbfx r6, r0, #9, #7
 add r4, r4, r5
 eor r4, r4, r6
 bfi r4, r1, #4, #6
 bfc r4, #20, #3
 uxtb r5, r0
 uxtb r6, r0, ror #8
 sxtb r7, r1, ror #16
 uxth r8, r1
 sxth r9, r0
 add r4, r4, r5
 eor r4, r4, r6, lsl #3
 add r4, r4, r7
 eor r4, r4, r8
 add r4, r4, r9
 uxtah r4, r4, r0, ror #8
 clz r5, r0
 add r4, r4, r5
 rev r5, r1
 eor r4, r4, r5
 movw r5, #0xbeef
 movt r5, #0xdead
 eor r0, r4, r5
 pop {r4-r9, pc}
@ memory: r0 = place, r1 = number of words -> r0
memory:
 push {r4-r11, lr}
 mov r2, #0
 mov r3, r0
1: ldr r4, [r3], #4
 ldrb r5, [r3, #-3]
 ldrsb r6, [r3, #-2]
 ldrh r7, [r3, #-4]
 ldrsh r8, [r3, #-2]
 add r2, r2, r4, ror #3
 eor r2, r2, r5, lsl #5
 add r2, r2, r6
 eor r2, r2, r7
 add r2, r2, r8
 strb r2, [r3, #-1]
 strh r2, [r3, #-4]
 subs r1, r1, #1
 bne 1b
 ldmia r0!, {r4-r7}
 stmdb sp!, {r4-r7}
 ldrd r8, r9, [r0], #8
 ldrd r10, r11, [sp, #8]
 strd r8, r9, [r0, #-16]!
 add r2, r2, r10
 eor r2, r2, r11
 ldmib r0, {r4, r5}
 add r2, r2, r4
 eor r2, r2, r5
 mov r5, #2
 ldr r4, [r0, r5, lsl #2]!
 add r2, r2, r4
 str r2, [r0, -r5, lsl #1]
 ldmda r0, {r6, r7}
 add r2, r2, r6
 eor r2, r2, r7
 add sp, sp, #16
 mov r0, r2
 pop {r4-r11, pc}
@ calls: recursion, tail call, call through a register, stack
fib:
 cmp r0, #2
 bxlt lr
 push {r4, r5, lr}
 mov r4, r0
 sub r0, r0, #1
 bl fib
 mov r5, r0
 sub r0, r4, #2
 bl fib
 add r0, r0, r5
 pop {r4, r5, pc}
twice: add r0, r0, r0
 b plus
plus: add r0, r0, #3
 bx lr
calls:
 push {r4, lr}
 mov r4, r1
 and r0, r0, #15
 bl fib
 cmp r4, #0
 blne twice
 adr r3, plus
 blx r3
 tst r4, #1
 bleq plus
 pop {r4, pc}
@ a row of branches behind a computed one
table:
 and r1, r0, #7
 cmp r1, #4
 addls pc, pc, r1, lsl #2
 b 9f
 b 1f
 b 2f
 b 3f
 b 4f
 b 5f
1: add r0, r0, #100
2: add r0, r0, #10
 bx lr
3: eor r0, r0, #77
 bx lr
4: rsb r0, r0, #0
5: sub r0, r0, #5
 bx lr
9: mvn r0, r0
 bx lr
@ single numbers: r0, r1 = floats, r2 = a whole number -> r0
points:
 vpush {d8-d9}
 vmov s0, r0
 vmov s1, r1
 vmov s2, r2
 vcvt.f32.u32 s3, s2
 vcvt.f32.s32 s4, s2
 vadd.f32 s5, s0, s1
 vsub.f32 s6, s0, s3
 vmul.f32 s7, s1, s5
 vmla.f32 s7, s0, s1
 vmls.f32 s7, s5, s6
 vnmul.f32 s8, s0, s1
 vnmla.f32 s8, s1, s3
 vnmls.f32 s8, s0, s4
 vmov.f32 s9, #-0.5
 vcmpe.f32 s0, s1
 vmrs APSR_nzcv, fpscr
 vmovgt.f32 s9, #2.0
 vcvtmi.f32.u32 s5, s2
 vdivne.f32 s7, s7, s9
 vaddls.f32 s7, s7, s1
 vcmp.f32 s0, #0.0
 vmrs APSR_nzcv, fpscr
 vnegmi.f32 s0, s0
 vsqrt.f32 s10, s0
 vabs.f32 s11, s8
 vadd.f32 s7, s7, s10
 vmul.f32 s16, s11, s9
 vadd.f32 s7, s7, s16
 cmp r2, #49152
 vcvthi.f32.u32 s5, s2
 vsqrtls.f32 s5, s4
 vadd.f32 s7, s7, s5
 vcvt.s32.f32 s12, s7
 vcvt.u32.f32 s13, s11
 vmov r1, s12
 vmov r2, s13
 vmov r0, s7
 eor r0, r0, r1
 add r0, r0, r2
 vpop {d8-d9}
 bx lr
@ double numbers: r0:r1, r2:r3 -> r0
doubles:
 push {r4, lr}
 vpush {d8-d10}
 vmov d0, r0, r1
 vmov d17, r2, r3
 vadd.f64 d2, d0, d17
 vsub.f64 d3, d0, d17
 vmul.f64 d4, d2, d3
 vmla.f64 d4, d0, d17
 vmls.f64 d4, d2, d17
 vnmul.f64 d5, d0, d2
 vcmpe.f64 d0, d17
 vmrs APSR_nzcv, fpscr
 vdivhi.f64 d4, d4, d2
 vnegcc.f64 d4, d4
 vabs.f64 d6, d5
 vsqrt.f64 d6, d6
 vadd.f64 d4, d4, d6
 vmov.f64 d7, #1.5
 vmul.f64 d4, d4, d7
 vcvt.f32.f64 s20, d4
 vcvt.f64.f32 d8, s20
 vcvt.s32.f64 s0, d4
 vcvt.u32.f64 s1, d6
 vsub.f64 d8, d8, d4
 sub sp, sp, #16
 vstr d8, [sp, #8]
 vstmia sp, {s0, s1}
 ldmia sp, {r0, r1, r2, r3}
 vldr s2, [sp]
 vcvt.f64.s32 d9, s2
 vmov r4, s18
 add sp, sp, #16
 eor r0, r0, r1
 add r0, r0, r2, lsr #12
 eor r0, r0, r3
 add r0, r0, r4
 vmov r1, s20
 eor r0, r0, r1
 vpop {d8-d10}
 pop {r4, pc}
