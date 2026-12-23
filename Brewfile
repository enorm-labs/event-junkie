# The tools this repository's builds, hooks, gates and scripts call, for `brew bundle`.
# scripts/setup-mac.sh runs it; EJ_OPERATOR=1 adds what reaching the clusters takes.

# Homebrew strips PATH before reading this file and keeps the caller's in HOMEBREW_PATH.
def on_path?(command)
  ENV.fetch("HOMEBREW_PATH", ENV["PATH"]).split(":").any? { |dir| File.executable?(File.join(dir, command)) }
end

# Homebrew drops every variable without the HOMEBREW_ prefix, so setup-mac.sh passes EJ_* as HOMEBREW_EJ_*.
def flag?(name)
  ENV["HOMEBREW_#{name}"] == "1"
end

tap "fluxcd/tap"

# Build, run and the local stack
brew "git"
brew "gh"
brew "jq"
brew "yq"
brew "direnv"
brew "nvm"
brew "postgresql@17"
brew "uv"
# Docker Desktop, or Colima and the open-source CLI with EJ_COLIMA=1 or once colima is installed (docs/DEVELOPMENT.md § Colima).
if flag?("EJ_COLIMA") || on_path?("colima")
  brew "colima"
  brew "docker"
  brew "docker-compose"
  brew "docker-buildx"
else
  # A cask refuses to overwrite an app installed without Homebrew, so skip what is already there.
  cask "docker-desktop" unless File.exist?("/Applications/Docker.app")
end
cask "ijhttp" unless on_path?("ijhttp")
cask "claude-code" unless on_path?("claude")

# The language servers the kotlin-lsp and typescript-lsp plugins in .claude/settings.json start
cask "kotlin-lsp" unless on_path?("kotlin-lsp")
brew "typescript-language-server"

# The commit hooks and the /verify gates
brew "pre-commit"
brew "gitleaks"
brew "shellcheck"
brew "shfmt"
brew "ruff"
brew "hadolint"
brew "opentofu"
brew "helm"
brew "fluxcd/tap/flux"
brew "lychee"

# Optional jobs: k3d rehearsal, load tests, diagrams, stickers
brew "k3d"
brew "crane"
brew "k6"
brew "graphviz"
brew "librsvg"

if flag?("EJ_OPERATOR")
  brew "wireguard-tools"
  brew "kubernetes-cli"
  brew "kubectx"
  brew "k9s"
  brew "sops"
  brew "age"
  brew "cosign"
  # gpg: the signed SHA256SUMS of a node-pin release (rclone) before its checksums go into variables.tf
  brew "gnupg"
  brew "scw"
  # gcloud: the Search Console API, through the event-junkie-seo project
  cask "gcloud-cli" unless on_path?("gcloud")
  # ffmpeg: post-reel.mjs encodes the Instagram reel drafts
  brew "ffmpeg"
  cask "keepassxc" unless File.exist?("/Applications/KeePassXC.app")
end
