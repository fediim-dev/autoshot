class Autoshot < Formula
  desc "CLI processor for Android screenshot test automation"
  homepage "https://github.com/fediim-dev/autoshot"
  url "https://github.com/fediim-dev/autoshot/releases/download/v1.0.0-beta01/autoshot-processor-1.0.0-beta01-standalone.jar"
  sha256 "fb274cada60a7b15cbf29acd429a2d9dbb2d2f669eade1be2b3e0e1ed2d12b4a"
  license "Apache-2.0"

  depends_on "openjdk"

  def install
    libexec.install "autoshot-processor-#{version}-standalone.jar" => "autoshot-processor.jar"
    bin.write_jar_script(
      libexec/"autoshot-processor.jar",
      "autoshot",
      main_class: "dev.fediim.autoshot.processor.CliMain",
    )
  end

  test do
    system "#{bin}/autoshot", "--help"
  end
end
