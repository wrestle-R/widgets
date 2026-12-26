import type { AppProps } from "next/app";
import "@fontsource-variable/inter";
import "@fontsource-variable/space-grotesk";
import "../styles/style.css";

export default function App({ Component, pageProps }: AppProps) {
  return <Component {...pageProps} />;
}
