import { useEffect, useRef, useState } from "react";
import style from "./HeroVideo.module.css";

const HERO_VIDEO_SRC = `${import.meta.env.BASE_URL}videos/hero.mp4`;

export default function HeroVideo() {
  const videoRef = useRef<HTMLVideoElement>(null);
  const [ready, setReady] = useState(false);

  useEffect(() => {
    const video = videoRef.current;
    if (!video) return;

    const reducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)");
    let visible = true;
    const syncPlayback = () => {
      if (reducedMotion.matches || !visible || document.hidden) {
        video.pause();
      } else {
        void video.play().catch(() => {});
      }
    };
    const observer = window.IntersectionObserver
      ? new IntersectionObserver(([entry]) => {
          visible = entry.isIntersecting;
          syncPlayback();
        }, { threshold: 0 })
      : null;

    observer?.observe(video);
    reducedMotion.addEventListener("change", syncPlayback);
    document.addEventListener("visibilitychange", syncPlayback);
    syncPlayback();

    return () => {
      observer?.disconnect();
      reducedMotion.removeEventListener("change", syncPlayback);
      document.removeEventListener("visibilitychange", syncPlayback);
      video.pause();
    };
  }, []);

  return (
    <div className={style.heroMedia} aria-hidden="true">
      <video
        ref={videoRef}
        className={style.heroVideo}
        data-ready={ready}
        src={HERO_VIDEO_SRC}
        autoPlay
        muted
        loop
        playsInline
        preload="metadata"
        disablePictureInPicture
        tabIndex={-1}
        onLoadedData={() => setReady(true)}
        onError={() => setReady(false)}
      />
      <div className={style.heroVideoOverlay} />
    </div>
  );
}
