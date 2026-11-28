/** In-page scroll only — never touch location.hash (hash routes to console). */
export function scrollToLandingSection(id: string) {
  const node = document.getElementById(id);
  if (!node) return;
  node.scrollIntoView({ behavior: 'smooth', block: 'start' });
}
