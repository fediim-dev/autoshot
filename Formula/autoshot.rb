class Autoshot < Formula
  desc "CLI processor for Android screenshot test automation"
  homepage "https://github.com/fediim-dev/autoshot"
  url "https://github.com/fediim-dev/autoshot/releases/download/v1.0.0-alpha02/autoshot-processor-1.0.0-alpha02-standalone.jar"
  sha256 "51a4e49cdbd30d1ccda84b8ef94b68d66e10aa059e12a379bbccb1c0cb8dacaf"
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
