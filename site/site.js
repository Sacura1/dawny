// Where privacy requests are sent: the Dawny service, which stores them for the team to answer.
const REQUESTS_URL = "https://dawny-agent.sacuramec1.workers.dev/v1/requests";

const nav = document.querySelector(".nav");
if (nav) {
  const onScroll = () => nav.classList.toggle("scrolled", window.scrollY > 8);
  onScroll();
  window.addEventListener("scroll", onScroll, { passive: true });
}

const reveals = document.querySelectorAll(".reveal");
if ("IntersectionObserver" in window) {
  const io = new IntersectionObserver((entries) => {
    for (const e of entries) {
      if (e.isIntersecting) {
        e.target.classList.add("in");
        io.unobserve(e.target);
      }
    }
  }, { rootMargin: "0px 0px -8% 0px" });
  reveals.forEach((el) => io.observe(el));
} else {
  reveals.forEach((el) => el.classList.add("in"));
}

const form = document.querySelector("#request-form");
if (form) {
  const status = form.querySelector(".status");
  const button = form.querySelector("button[type=submit]");
  const show = (kind, text) => {
    status.className = `status ${kind}`;
    status.textContent = text;
  };

  form.addEventListener("submit", async (event) => {
    event.preventDefault();
    const data = new FormData(form);
    const body = {
      kind: data.get("kind"),
      contact: String(data.get("contact") || "").trim(),
      wallet: String(data.get("wallet") || "").trim(),
      details: String(data.get("details") || "").trim(),
      website: String(data.get("website") || ""),
    };
    if (body.wallet && !/^0x[0-9a-fA-F]{40}$/.test(body.wallet)) {
      show("err", "That wallet address doesn't look right. It should start with 0x and have 40 more characters, or leave it empty.");
      return;
    }
    button.disabled = true;
    button.textContent = "Sending...";
    try {
      const res = await fetch(REQUESTS_URL, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(body),
      });
      const json = await res.json().catch(() => ({}));
      if (!res.ok) throw new Error(json?.error?.message || "The request couldn't be sent.");
      form.reset();
      show("ok", `Request received (reference ${json.id.slice(0, 8)}). We'll reply to your email within 30 days, usually much sooner.`);
    } catch (e) {
      show("err", `${e.message} Please try again in a moment.`);
    } finally {
      button.disabled = false;
      button.textContent = "Send request";
    }
  });
}
