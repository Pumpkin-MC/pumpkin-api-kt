(module
  (import "env" "memory" (memory 0))
  (import "wasi:random/random@0.3.0" "get-random-u64" (func $random (result i64)))

  ;; Kotlin/Wasm uses Preview 1 random_get to seed its runtime.
  (func (export "random_get") (param $ptr i32) (param $len i32) (result i32)
    (local $bits i64)
    (block $tail
      (loop $words
        (br_if $tail (i32.lt_u (local.get $len) (i32.const 8)))
        (i64.store (local.get $ptr) (call $random))
        (local.set $ptr (i32.add (local.get $ptr) (i32.const 8)))
        (local.set $len (i32.sub (local.get $len) (i32.const 8)))
        (br $words)))
    (if (local.get $len)
      (then
        (local.set $bits (call $random))
        (loop $bytes
          (i64.store8 (local.get $ptr) (local.get $bits))
          (local.set $bits (i64.shr_u (local.get $bits) (i64.const 8)))
          (local.set $ptr (i32.add (local.get $ptr) (i32.const 1)))
          (br_if $bytes (local.tee $len (i32.sub (local.get $len) (i32.const 1)))))))
    (i32.const 0)))
