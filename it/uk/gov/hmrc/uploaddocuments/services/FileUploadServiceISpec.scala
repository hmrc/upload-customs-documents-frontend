/*
 * Copyright 2022 HM Revenue & Customs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package uk.gov.hmrc.uploaddocuments.services

import org.mongodb.scala.bson.BsonDocument
import org.scalatest.BeforeAndAfterEach
import play.api.test.FakeRequest
import uk.gov.hmrc.uploaddocuments.models.fileUploadResultPush.*
import uk.gov.hmrc.uploaddocuments.models.*
import uk.gov.hmrc.uploaddocuments.repository.JourneyCacheRepository
import uk.gov.hmrc.uploaddocuments.repository.JourneyCacheRepository.DataKeys
import uk.gov.hmrc.uploaddocuments.stubs.ExternalApiStubs
import uk.gov.hmrc.uploaddocuments.support.TestData.*
import uk.gov.hmrc.uploaddocuments.support.{AppISpec, LogCapturing}
import uk.gov.hmrc.uploaddocuments.wiring.AppConfig

import scala.concurrent.Future
import org.mongodb.scala.SingleObservableFuture

class FileUploadServiceISpec extends AppISpec with ExternalApiStubs with LogCapturing with BeforeAndAfterEach {

  lazy val repo                  = app.injector.instanceOf[JourneyCacheRepository]
  lazy val testFileUploadService = app.injector.instanceOf[FileUploadService]
  lazy val appConfig             = app.injector.instanceOf[AppConfig]

  override def beforeEach(): Unit = {
    super.beforeEach()
    await(repo.collection.deleteMany(BsonDocument()).toFuture())
    await(repo.collection.countDocuments().toFuture()) shouldBe 0
  }

  "FileUploadService" when {

    "calling .putFiles()" should {

      "insert when no existing files present" in {

        await(repo.collection.countDocuments().toFuture()) shouldBe 0

        await(testFileUploadService.putFiles(nonEmptyFileUploads)(using journeyId)) shouldBe nonEmptyFileUploads

        await(repo.collection.countDocuments().toFuture()) shouldBe 1
        await(repo.get(journeyId.value)(DataKeys.uploadedFiles)) shouldBe Some(nonEmptyFileUploads)
      }

      "update when existing file present" in {

        await(repo.collection.countDocuments().toFuture()) shouldBe 0

        await(testFileUploadService.putFiles(nonEmptyFileUploads)(using journeyId))
        await(repo.collection.countDocuments().toFuture()) shouldBe 1

        val updatedRecord = nonEmptyFileUploads.copy(files = nonEmptyFileUploads.files :+ acceptedFileUpload)

        await(testFileUploadService.putFiles(updatedRecord)(using journeyId)) shouldBe updatedRecord

        await(repo.collection.countDocuments().toFuture()) shouldBe 1
        await(repo.get(journeyId.value)(DataKeys.uploadedFiles)) shouldBe Some(updatedRecord)
      }
    }

    "calling .getFiles()" should {

      "return None when no journey exists" in {

        await(repo.collection.countDocuments().toFuture()) shouldBe 0

        await(testFileUploadService.getFiles(using journeyId)) shouldBe None
      }

      "return an empty FileUploads when no files exist" in {

        await(repo.collection.countDocuments().toFuture()) shouldBe 0

        await(testFileUploadService.putFiles(FileUploads())(using journeyId))
        await(repo.collection.countDocuments().toFuture()) shouldBe 1

        await(testFileUploadService.getFiles(using journeyId)) shouldBe Some(FileUploads())
      }

      "return non-empty FileUploads when files exist" in {

        await(repo.collection.countDocuments().toFuture()) shouldBe 0

        val files = FileUploads(Seq(fileUploadInitiated, acceptedFileUpload))

        await(testFileUploadService.putFiles(files)(using journeyId))
        await(repo.collection.countDocuments().toFuture()) shouldBe 1

        await(testFileUploadService.getFiles(using journeyId)) shouldBe Some(files)
      }
    }

    "calling .withFiles()" should {

      def testWithFiles(): Option[FileUploads] =
        await(
          testFileUploadService.withFiles[Option[FileUploads]](
            journeyNotFoundResult = Future.successful(None)
          )(files => Future.successful(Some(files)))(using journeyId)
        )

      "execute the journeyNotFound result when no journey found" in {

        withCaptureOfLoggingFrom(testFileUploadService.logger) { logs =>
          testWithFiles() shouldBe None

          logExists("[withFiles] No files exist for the supplied journeyID")(logs)
          logExists(s"[withFiles] journeyId: '$journeyId'")(logs)
        }
      }

      "execute f() when no journey is found" in {

        await(testFileUploadService.putFiles(FileUploads())(using journeyId))
        testWithFiles() shouldBe Some(FileUploads())
      }
    }

    "calling .markFileAsPosted()" should {

      "when a file exists with the supplied key" must {

        "update the file and mark its state as POSTED" in {

          val files = FileUploads(Seq(acceptedFileUpload, fileUploadInitiated))
          val key   = fileUploadInitiated.reference

          await(testFileUploadService.putFiles(files)(using journeyId))
          await(repo.collection.countDocuments().toFuture()) shouldBe 1

          val updatedFiles = FileUploads(
            Seq(
              acceptedFileUpload,
              FileUpload.Posted(Nonce.Any, Timestamp.Any, key)
            )
          )

          await(testFileUploadService.markFileAsPosted(key)(using journeyId)) shouldBe Some(updatedFiles)
          await(repo.collection.countDocuments().toFuture()) shouldBe 1

          await(testFileUploadService.getFiles(using journeyId)) shouldBe Some(updatedFiles)
        }
      }

      "when a file DOES NOT exist with the supplied key" must {

        "update nothing and keep the state unchanged (output a warning log)" in {

          val files = FileUploads(Seq(acceptedFileUpload, fileUploadInitiated))

          await(testFileUploadService.putFiles(files)(using journeyId))
          await(repo.collection.countDocuments().toFuture()) shouldBe 1

          withCaptureOfLoggingFrom(testFileUploadService.logger) { logs =>
            await(testFileUploadService.markFileAsPosted("invalidKey")(using journeyId)) shouldBe None

            logExists("[markFileAsPosted] No file with the supplied journeyID & key was updated and marked as posted")(
              logs
            )
            logExists(
              s"[markFileAsPosted] No file with the supplied journeyID: '$journeyId' & key: 'invalidKey' was updated and marked as posted"
            )(logs)
          }

          await(repo.collection.countDocuments().toFuture()) shouldBe 1

          await(testFileUploadService.getFiles(using journeyId)) shouldBe Some(files)
        }
      }

      "when a journeyID DOES NOT exist with" must {

        "do nothing but log error" in {

          withCaptureOfLoggingFrom(testFileUploadService.logger) { logs =>
            await(
              testFileUploadService.markFileAsPosted("invalidKey")(using JourneyId("invalidJourneyId"))
            ) shouldBe None

            logExists("[withFiles] No files exist for the supplied journeyID")(logs)
            logExists("[withFiles] journeyId: 'invalidJourneyId'")(logs)
          }
        }
      }

      "when a file exists with the supplied key and errored rows are present" must {

        "update the file, mark its state as POSTED, and preserve the errored rows" in {

          val files = FileUploads(Seq(fileUploadInitiated, fileUploadRejected, acceptedFileUpload))
          val key   = fileUploadInitiated.reference

          await(testFileUploadService.putFiles(files)(using journeyId))
          await(repo.collection.countDocuments().toFuture()) shouldBe 1

          val updatedFiles = FileUploads(
            Seq(
              FileUpload.Posted(Nonce.Any, Timestamp.Any, key),
              fileUploadRejected,
              acceptedFileUpload
            )
          )

          await(testFileUploadService.markFileAsPosted(key)(using journeyId)) shouldBe Some(updatedFiles)
          await(repo.collection.countDocuments().toFuture()) shouldBe 1

          await(testFileUploadService.getFiles(using journeyId)) shouldBe Some(updatedFiles)
        }
      }

      "when a file DOES NOT exist with the supplied key and errored rows are present" must {

        "leave the errored rows untouched" in {

          val files = FileUploads(Seq(fileUploadRejected))

          await(testFileUploadService.putFiles(files)(using journeyId))
          await(repo.collection.countDocuments().toFuture()) shouldBe 1

          await(testFileUploadService.markFileAsPosted("no-such-key")(using journeyId)) shouldBe None

          await(repo.collection.countDocuments().toFuture()) shouldBe 1
          await(testFileUploadService.getFiles(using journeyId)) shouldBe Some(files)
        }
      }
    }

    "calling .putInitiatedFile()" should {

      "drop the previous Initiated file, and replace it with new one while keeping all other files (accepted, posted, errored)" in {

        val rejected = FileUpload.Rejected(Nonce.Any, Timestamp.Any, "ref-rej", s3Errors("ref-rej"))
        val existing = FileUploads(Seq(acceptedFileUpload, fileUploadPosted, rejected, fileUploadInitiated))

        await(testFileUploadService.putFiles(existing)(using journeyId))
        await(repo.collection.countDocuments().toFuture()) shouldBe 1

        val newNonce       = Nonce(999)
        val upscanResponse = UpscanInitiateResponse("new-ref", UploadRequest("href", Map.empty[String, String]))
        val newInitiated =
          FileUpload.Initiated(newNonce, Timestamp.Any, "new-ref", Some(upscanResponse.uploadRequest), None)

        val expected = FileUploads(Seq(acceptedFileUpload, fileUploadPosted, rejected, newInitiated))

        await(testFileUploadService.putInitiatedFile(newNonce, upscanResponse)(using journeyId)) shouldBe Some(expected)
        await(repo.collection.countDocuments().toFuture()) shouldBe 1
        await(testFileUploadService.getFiles(using journeyId)) shouldBe Some(expected)
      }

      "clear errored files when there are no accepted or posted files (fresh batch start / retry after all failures)" in {

        val newNonce       = Nonce(999)
        val upscanResponse = UpscanInitiateResponse("new-ref", UploadRequest("href", Map.empty[String, String]))
        val newInitiated   = FileUpload.Initiated(newNonce, Timestamp.Any, "new-ref", Some(upscanResponse.uploadRequest), None)

        val existing = FileUploads(Seq(fileUploadFailed, fileUploadRejected, fileUploadInitiated))

        await(testFileUploadService.putFiles(existing)(using journeyId))
        await(repo.collection.countDocuments().toFuture()) shouldBe 1

        val expected = FileUploads(Seq(newInitiated))

        await(testFileUploadService.putInitiatedFile(newNonce, upscanResponse)(using journeyId)) shouldBe Some(expected)
        await(repo.collection.countDocuments().toFuture()) shouldBe 1
        await(testFileUploadService.getFiles(using journeyId)) shouldBe Some(expected)
      }

      "preserve errored files when accepted or posted files are present (mid-batch)" in {

        val newNonce       = Nonce(999)
        val upscanResponse = UpscanInitiateResponse("new-ref", UploadRequest("href", Map.empty[String, String]))
        val newInitiated   = FileUpload.Initiated(newNonce, Timestamp.Any, "new-ref", Some(upscanResponse.uploadRequest), None)

        val existing = FileUploads(Seq(acceptedFileUpload, fileUploadFailed, fileUploadInitiated))

        await(testFileUploadService.putFiles(existing)(using journeyId))
        await(repo.collection.countDocuments().toFuture()) shouldBe 1

        val expected = FileUploads(Seq(acceptedFileUpload, fileUploadFailed, newInitiated))

        await(testFileUploadService.putInitiatedFile(newNonce, upscanResponse)(using journeyId)) shouldBe Some(expected)
        await(repo.collection.countDocuments().toFuture()) shouldBe 1
        await(testFileUploadService.getFiles(using journeyId)) shouldBe Some(expected)
      }

      "return None when the journey does not exist" in {

        val upscanResponse = UpscanInitiateResponse("new-ref", UploadRequest("href", Map.empty[String, String]))

        await(
          testFileUploadService.putInitiatedFile(Nonce.Any, upscanResponse)(using JourneyId("invalidJourneyId"))
        ) shouldBe None
      }
    }

    "calling .markFileAsRejected()" should {

      "when a file exists with the supplied key" must {

        "update the file and mark its state as REJECTED" in {

          val files = FileUploads(Seq(acceptedFileUpload, fileUploadPosted))
          val key   = fileUploadPosted.reference

          await(testFileUploadService.putFiles(files)(using journeyId))
          await(repo.collection.countDocuments().toFuture()) shouldBe 1

          val updatedFiles = FileUploads(
            Seq(
              acceptedFileUpload,
              FileUpload.Rejected(Nonce.Any, Timestamp.Any, key, s3Errors(key))
            )
          )

          await(
            testFileUploadService
              .markFileAsRejected(s3Errors(key))(using journeyId, FileUploadContext(fileUploadSessionConfig))
          ) shouldBe Some(updatedFiles)
          await(repo.collection.countDocuments().toFuture()) shouldBe 1

          await(testFileUploadService.getFiles(using journeyId)) shouldBe Some(updatedFiles)
        }
      }

      "when a file DOES NOT exist with the supplied key" must {

        "update nothing and keep the state unchanged (output a warning log)" in {

          val files = FileUploads(Seq(acceptedFileUpload, fileUploadPosted))

          await(testFileUploadService.putFiles(files)(using journeyId))
          await(repo.collection.countDocuments().toFuture()) shouldBe 1

          withCaptureOfLoggingFrom(testFileUploadService.logger) { logs =>
            await(
              testFileUploadService
                .markFileAsRejected(s3Errors("invalidKey"))(using journeyId, FileUploadContext(fileUploadSessionConfig))
            ) shouldBe None

            logExists(
              "[markFileAsRejected] No file with the supplied journeyID & key was updated and marked as rejected"
            )(logs)
            logExists(
              s"[markFileAsRejected] No file with the supplied journeyID: '$journeyId' & key: 'invalidKey' was updated and marked as rejected"
            )(logs)
          }

          await(repo.collection.countDocuments().toFuture()) shouldBe 1

          await(testFileUploadService.getFiles(using journeyId)) shouldBe Some(files)
        }
      }

      "when a journeyID DOES NOT exist with" must {

        "do nothing but log error" in {

          withCaptureOfLoggingFrom(testFileUploadService.logger) { logs =>
            await(
              testFileUploadService.markFileAsRejected(s3Errors("invalidKey"))(using
                JourneyId("invalidJourneyId"),
                FileUploadContext(fileUploadSessionConfig)
              )
            ) shouldBe None

            logExists("[withFiles] No files exist for the supplied journeyID")(logs)
            logExists("[withFiles] journeyId: 'invalidJourneyId'")(logs)
          }
        }
      }
    }

    "calling .markFileWithUpscanResponseAndNotifyHost()" when {

      "a file exists with the supplied Nonce" when {

        "the response from Upscan is Ready" when {

          "the response is ACCEPTED" when {

            "the file uploaded was a DUPLICATE (same checksum)" must {

              "update the files to mark it as a Duplicate and NOT push a notification to the host service" in {

                val files = FileUploads(Seq(acceptedFileUpload, fileUploadPosted))

                await(testFileUploadService.putFiles(files)(using journeyId))
                await(repo.collection.countDocuments().toFuture()) shouldBe 1

                val updatedFiles = FileUploads(
                  Seq(
                    acceptedFileUpload,
                    FileUpload.Duplicate(
                      nonce = fileUploadPosted.nonce,
                      timestamp = Timestamp.Any,
                      reference = fileUploadPosted.reference,
                      checksum = acceptedFileUpload.checksum,
                      existingFileName = acceptedFileUpload.fileName,
                      duplicateFileName = "file.png"
                    )
                  )
                )

                await(
                  testFileUploadService.markFileWithUpscanResponseAndNotifyHost(
                    notification = upscanFileReady(fileUploadPosted.reference, acceptedFileUpload.checksum),
                    requestNonce = fileUploadPosted.nonce
                  )(using FileUploadContext(fileUploadSessionConfig), journeyId, hc(using FakeRequest()))
                ) shouldBe Some(updatedFiles)

                await(repo.collection.countDocuments().toFuture()) shouldBe 1

                await(testFileUploadService.getFiles(using journeyId)) shouldBe Some(updatedFiles)
              }
            }

            "the file uploaded is NOT a DUPLICATE (different checksum)" must {

              "update the files to mark it as ACCEPTED and push a notification to inform the host service" in {

                val files             = FileUploads(Seq(acceptedFileUpload, fileUploadPosted))
                val fileUploadContext = FileUploadContext(fileUploadSessionConfig)

                await(testFileUploadService.putFiles(files)(using journeyId))
                await(repo.collection.countDocuments().toFuture()) shouldBe 1

                val upscanNotification = upscanFileReady(fileUploadPosted.reference)
                val updatedFiles = FileUploads(
                  Seq(
                    acceptedFileUpload,
                    FileUpload.Accepted(
                      nonce = fileUploadPosted.nonce,
                      timestamp = Timestamp.Any,
                      reference = fileUploadPosted.reference,
                      checksum = upscanNotification.uploadDetails.checksum,
                      url = upscanNotification.downloadUrl,
                      uploadTimestamp = upscanNotification.uploadDetails.uploadTimestamp,
                      fileName = upscanNotification.uploadDetails.fileName,
                      fileMimeType = upscanNotification.uploadDetails.fileMimeType,
                      fileSize = upscanNotification.uploadDetails.size
                    )
                  )
                )

                givenResultPushEndpoint(
                  path = "/result-post-url",
                  payload = Payload(Request(fileUploadContext, updatedFiles), appConfig.baseExternalCallbackUrl),
                  status = 204
                )

                await(
                  testFileUploadService.markFileWithUpscanResponseAndNotifyHost(
                    notification = upscanNotification,
                    requestNonce = fileUploadPosted.nonce
                  )(using fileUploadContext, journeyId, hc(using FakeRequest()))
                ) shouldBe Some(updatedFiles)

                await(repo.collection.countDocuments().toFuture()) shouldBe 1

                await(testFileUploadService.getFiles(using journeyId)) shouldBe Some(updatedFiles)
              }
            }
          }

          "allowedFileExtensions is configured" when {

            "the uploaded file's extension does NOT match" must {

              "mark the file as FAILED with INVALID_EXTENSION and NOT push a notification to the host service" in {

                val configWithExtensions = fileUploadSessionConfig.copy(allowedFileExtensions = Some(".pdf,.xlsx"))
                val fileUploadContext    = FileUploadContext(configWithExtensions)
                val files                = FileUploads(Seq(acceptedFileUpload, fileUploadPosted))

                await(testFileUploadService.putFiles(files)(using journeyId))
                await(repo.collection.countDocuments().toFuture()) shouldBe 1

                // upscanFileReady defaults to "file.png" which is not in .pdf,.xlsx
                val upscanNotification = upscanFileReady(fileUploadPosted.reference)
                val updatedFiles = FileUploads(
                  Seq(
                    acceptedFileUpload,
                    FileUpload.Failed(
                      nonce = fileUploadPosted.nonce,
                      timestamp = Timestamp.Any,
                      reference = fileUploadPosted.reference,
                      details = UpscanNotification.FailureDetails(
                        UpscanNotification.REJECTED,
                        "INVALID_EXTENSION:.pdf,.xlsx"
                      )
                    )
                  )
                )

                await(
                  testFileUploadService.markFileWithUpscanResponseAndNotifyHost(
                    notification = upscanNotification,
                    requestNonce = fileUploadPosted.nonce
                  )(using fileUploadContext, journeyId, hc(using FakeRequest()))
                ) shouldBe Some(updatedFiles)

                await(repo.collection.countDocuments().toFuture()) shouldBe 1
                await(testFileUploadService.getFiles(using journeyId)) shouldBe Some(updatedFiles)

                eventually {
                  verifyResultPushHasNotHappened("/result-post-url")
                }
              }
            }

            "the uploaded file's extension matches" must {

              "mark the file as ACCEPTED and push a notification to the host service" in {

                val configWithExtensions = fileUploadSessionConfig.copy(allowedFileExtensions = Some(".pdf,.png"))
                val fileUploadContext    = FileUploadContext(configWithExtensions)
                val files                = FileUploads(Seq(acceptedFileUpload, fileUploadPosted))

                await(testFileUploadService.putFiles(files)(using journeyId))
                await(repo.collection.countDocuments().toFuture()) shouldBe 1

                // upscanFileReady defaults to "file.png" which is in .pdf,.png
                val upscanNotification = upscanFileReady(fileUploadPosted.reference)
                val updatedFiles = FileUploads(
                  Seq(
                    acceptedFileUpload,
                    FileUpload.Accepted(
                      nonce = fileUploadPosted.nonce,
                      timestamp = Timestamp.Any,
                      reference = fileUploadPosted.reference,
                      checksum = upscanNotification.uploadDetails.checksum,
                      url = upscanNotification.downloadUrl,
                      uploadTimestamp = upscanNotification.uploadDetails.uploadTimestamp,
                      fileName = upscanNotification.uploadDetails.fileName,
                      fileMimeType = upscanNotification.uploadDetails.fileMimeType,
                      fileSize = upscanNotification.uploadDetails.size
                    )
                  )
                )

                givenResultPushEndpoint(
                  path = "/result-post-url",
                  payload = Payload(Request(fileUploadContext, updatedFiles), appConfig.baseExternalCallbackUrl),
                  status = 204
                )

                await(
                  testFileUploadService.markFileWithUpscanResponseAndNotifyHost(
                    notification = upscanNotification,
                    requestNonce = fileUploadPosted.nonce
                  )(using fileUploadContext, journeyId, hc(using FakeRequest()))
                ) shouldBe Some(updatedFiles)

                await(repo.collection.countDocuments().toFuture()) shouldBe 1
                await(testFileUploadService.getFiles(using journeyId)) shouldBe Some(updatedFiles)
              }
            }

          }

          "the response is FAILED (QUARANTINED)" must {

            "update the files to mark it as FAILED and do NOT push a notification to inform the host service" in {

              val files             = FileUploads(Seq(acceptedFileUpload, fileUploadPosted))
              val fileUploadContext = FileUploadContext(fileUploadSessionConfig)

              await(testFileUploadService.putFiles(files)(using journeyId))
              await(repo.collection.countDocuments().toFuture()) shouldBe 1

              val upscanNotification = upscanFailed(fileUploadPosted.reference)
              val updatedFiles = FileUploads(
                Seq(
                  acceptedFileUpload,
                  FileUpload.Failed(
                    fileUploadPosted.nonce,
                    Timestamp.Any,
                    fileUploadPosted.reference,
                    upscanNotification.failureDetails
                  )
                )
              )

              await(
                testFileUploadService.markFileWithUpscanResponseAndNotifyHost(
                  notification = upscanNotification,
                  requestNonce = fileUploadPosted.nonce
                )(using fileUploadContext, journeyId, hc(using FakeRequest()))
              ) shouldBe Some(updatedFiles)

              await(repo.collection.countDocuments().toFuture()) shouldBe 1

              await(testFileUploadService.getFiles(using journeyId)) shouldBe Some(updatedFiles)
            }
          }
        }
      }

      "when a file DOES NOT exist with the supplied Nonce" must {

        "update nothing and keep the FileUploads unchanged (output a warning log)" in {

          val files = FileUploads(Seq(acceptedFileUpload, fileUploadPosted))

          await(testFileUploadService.putFiles(files)(using journeyId))
          await(repo.collection.countDocuments().toFuture()) shouldBe 1

          withCaptureOfLoggingFrom(testFileUploadService.logger) { logs =>
            await(
              testFileUploadService.markFileWithUpscanResponseAndNotifyHost(
                notification = upscanFileReady("invalidKey"),
                requestNonce = Nonce("notExist")
              )(using FileUploadContext(fileUploadSessionConfig), journeyId, hc(using FakeRequest()))
            ) shouldBe Some(files)

            logExists(
              "[markFileWithUpscanResponseAndNotifyHost] No files were updated following the callback from Upscan"
            )(logs)
            logExists(
              s"[markFileWithUpscanResponseAndNotifyHost] No files were updated following the callback from Upscan. journeyId: '$journeyId', upscanRef: 'invalidKey'"
            )(logs)
          }

          await(repo.collection.countDocuments().toFuture()) shouldBe 1

          await(testFileUploadService.getFiles(using journeyId)) shouldBe Some(files)
        }
      }

      "when a journeyID DOES NOT exist" must {

        "do nothing but log error" in {

          withCaptureOfLoggingFrom(testFileUploadService.logger) { logs =>
            await(
              testFileUploadService.markFileWithUpscanResponseAndNotifyHost(
                notification = upscanFileReady("foo"),
                requestNonce = Nonce.Any
              )(using
                FileUploadContext(fileUploadSessionConfig),
                JourneyId("invalidJourneyId"),
                hc(using FakeRequest())
              )
            ) shouldBe None

            logExists("[withFiles] No files exist for the supplied journeyID")(logs)
            logExists("[withFiles] journeyId: 'invalidJourneyId'")(logs)
          }
        }
      }
    }
  }
}
