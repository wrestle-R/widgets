import { Layout } from "../components/layout";

export default function NotFoundPage() {
  return (
    <Layout title="404: This page could not be found." description="Page not found.">
      <main className="wrap not-found">
        <h1>404</h1>
        <h2>This page could not be found.</h2>
      </main>
    </Layout>
  );
}
