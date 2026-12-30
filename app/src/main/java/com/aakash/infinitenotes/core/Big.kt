package com.aakash.infinitenotes.core

import java.math.BigInteger

/**
 * An exact coordinate: m * 2^-p. Plain doubles run out of digits after about 2^50 of zoom;
 * this never does, so ink written at any depth stays exactly where it was put.
 */
class Big(val m: BigInteger, val p: Int) {

    /** This coordinate plus [d], kept fine enough for sub-pixel accuracy at [scale] px per unit. */
    fun plus(d: Double, scale: Double): Big {
        val keep = maxOf(Math.getExponent(scale) + 12, 0)
        val b = of(d)
        val q = maxOf(p, b.p)
        val sum = m.shiftLeft(q - p).add(b.m.shiftLeft(q - b.p))
        return if (q > keep) Big(sum.shiftRight(q - keep), keep) else Big(sum, q)
    }

    operator fun plus(o: Big): Big { val q = maxOf(p, o.p); return Big(m.shiftLeft(q - p).add(o.m.shiftLeft(q - o.p)), q) }
    /** The exact difference, for when a double would be too coarse. */
    fun less(o: Big): Big { val q = maxOf(p, o.p); return Big(m.shiftLeft(q - p).subtract(o.m.shiftLeft(q - o.p)), q) }
    operator fun times(d: Double): Big { val b = of(d); return Big(m.multiply(b.m), p + b.p) }
    /** Drops digits finer than a small part of a pixel at [scale]. */
    fun trim(scale: Double): Big { val keep = maxOf(Math.getExponent(scale) + 14, 0); return if (p > keep) Big(m.shiftRight(p - keep), keep) else this }

    /** Subtracts exactly, and only then rounds to a double. */
    operator fun minus(o: Big): Double {
        val q = maxOf(p, o.p)
        return toDouble(m.shiftLeft(q - p).subtract(o.m.shiftLeft(q - o.p)), q)
    }

    /** Remainder after dividing by 2^e, always in [0, 2^e). */
    fun modPow2(e: Int): Double {
        val bits = p + e
        if (bits <= 0) return 0.0
        return toDouble(m.mod(BigInteger.ONE.shiftLeft(bits)), p)
    }

    override fun toString() = m.toString(36) + ":" + p

    companion object {
        val ZERO = Big(BigInteger.ZERO, 0)

        fun of(d: Double): Big {
            if (d == 0.0) return ZERO
            val e = maxOf(Math.getExponent(d), -1022)
            // d * 2^(52-e) is a whole number; scale in two steps so tiny values do not overflow.
            val half = (52 - e) / 2
            val whole = Math.scalb(Math.scalb(d, half), 52 - e - half).toLong()
            return Big(BigInteger.valueOf(whole), 52 - e)
        }

        fun parse(s: String): Big {
            val i = s.indexOf(':')
            return Big(BigInteger(s.substring(0, i), 36), s.substring(i + 1).toInt())
        }

        private fun toDouble(m: BigInteger, p: Int): Double {
            val extra = maxOf(m.bitLength() - 62, 0)
            return Math.scalb(m.shiftRight(extra).toLong().toDouble(), extra - p)
        }
    }
}
