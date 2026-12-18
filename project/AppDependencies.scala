import sbt.*

object AppDependencies {

  val bootstrapVersion     = "10.10.0"
  val playSuffix           = "-play-30"

  val compile: Seq[ModuleID] = Seq(
    "uk.gov.hmrc"                  %% s"bootstrap-frontend$playSuffix"  % bootstrapVersion,
    "uk.gov.hmrc.mongo"            %% "hmrc-mongo-play-30"              % "2.15.0",
    "uk.gov.hmrc"                  %% "play-frontend-hmrc-play-30"      % "13.19.0",
    "com.sun.mail"                  % "jakarta.mail"                    % "2.0.2",
    "org.jsoup"                     % "jsoup"                           % "1.24.1",
    "com.fasterxml.jackson.module" %% "jackson-module-scala"            % "2.21.4",
    "uk.gov.hmrc.objectstore"      %% "object-store-client-play-30"     % "2.6.0"
  )

  val test: Seq[ModuleID] = Seq(
    "org.scalamock"          %% "scalamock"                   % "7.5.5"           % "test",
    "org.scalatest"          %% "scalatest"                   % "3.2.20"          % "test, it",
    "com.vladsch.flexmark"    % "flexmark-all"                % "0.64.8"          % "test, it",
    "org.scalameta"          %% "munit-diff"                  % "1.3.2"           % "test, it",
    "org.scalacheck"         %% "scalacheck"                  % "1.19.0"          % "test, it",
    "org.scalatestplus"      %% "scalacheck-1-18"             % "3.2.19.0"        % "test, it",
    "org.scalatestplus.play" %% "scalatestplus-play"          % "7.0.2"           % "test, it",
    "com.github.tomakehurst"  % "wiremock-jre8"               % "3.0.1"           % "it",
    "uk.gov.hmrc"            %% s"bootstrap-test$playSuffix"  % bootstrapVersion  % "test"
  )
}
