import React from "react";
import { motion } from "motion/react";
import { Footprints } from "lucide-react";

interface DynamicShoeProps {
  spm: number;
  isMoving: boolean;
}

export default function DynamicShoe({ spm, isMoving }: DynamicShoeProps) {
  // Convert steps per minute to seconds per step
  // 120 SPM = 2 steps per second = 0.5s per step
  const stepDuration = 60 / spm;

  return (
    <div className="relative flex flex-col items-center justify-center h-48 w-48 mx-auto" id="dynamic-shoe-container">
      {/* Dynamic Pulsing Halo Rings */}
      {isMoving && (
        <>
          <motion.div
            className="absolute inset-0 rounded-full bg-emerald-500/10 border border-emerald-500/20"
            animate={{
              scale: [1, 1.4, 1],
              opacity: [0.6, 0, 0.6],
            }}
            transition={{
              duration: stepDuration,
              repeat: Infinity,
              ease: "easeInOut",
            }}
          />
          <motion.div
            className="absolute inset-4 rounded-full bg-emerald-500/5 border border-emerald-500/10"
            animate={{
              scale: [1, 1.25, 1],
              opacity: [0.4, 0, 0.4],
            }}
            transition={{
              duration: stepDuration,
              delay: stepDuration * 0.25,
              repeat: Infinity,
              ease: "easeInOut",
            }}
          />
        </>
      )}

      {/* Main Glass Circle Carrier */}
      <div className="relative z-10 p-6 rounded-full bg-slate-900/80 border border-slate-700/50 shadow-xl shadow-black/40 flex items-center justify-center">
        <motion.div
          animate={
            isMoving
              ? {
                  y: [0, -18, 0],
                  rotate: [0, -8, 8, 0],
                }
              : { y: 0, rotate: 0 }
          }
          transition={{
            duration: stepDuration,
            repeat: Infinity,
            ease: "easeInOut",
          }}
          className="text-emerald-400"
        >
          {/* Custom Stylized Footprints Vector */}
          <div className="relative flex items-center justify-center w-20 h-20 bg-slate-850 rounded-full border border-slate-750 p-2 shadow-inner shadow-black">
            <Footprints className="w-12 h-12 stroke-[1.5] text-emerald-400 drop-shadow-[0_0_10px_rgba(16,185,129,0.4)]" />
            
            {/* Pulsing indicator dots */}
            {isMoving && (
              <span className="absolute top-2 right-2 flex h-3.5 w-3.5">
                <span className="animate-ping absolute inline-flex h-full w-full rounded-full bg-emerald-400 opacity-75"></span>
                <span className="relative inline-flex rounded-full h-3.5 w-3.5 bg-emerald-500"></span>
              </span>
            )}
          </div>
        </motion.div>
      </div>

      {/* Bounce Landing Shadow */}
      <motion.div
        className="absolute bottom-4 left-1/2 -translate-x-1/2 h-1.5 bg-black/40 blur-[3px] rounded-full"
        animate={
          isMoving
            ? {
                width: ["60px", "35px", "60px"],
                opacity: [0.6, 0.2, 0.6],
              }
            : { width: "60px", opacity: 0.6 }
        }
        transition={{
          duration: stepDuration,
          repeat: Infinity,
          ease: "easeInOut",
        }}
      />
    </div>
  );
}
